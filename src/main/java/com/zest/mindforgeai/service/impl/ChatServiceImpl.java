package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.client.ai.chat.dto.ChatRequest;
import com.zest.mindforgeai.client.ai.chat.dto.ChatResponse;
import com.zest.mindforgeai.client.ai.chat.dto.RagSource;
import com.zest.mindforgeai.client.ai.chat.dto.HistoryItem;
import com.zest.mindforgeai.client.ai.chat.dto.SearchRequest;
import com.zest.mindforgeai.client.ai.chat.dto.SearchResponse;
import com.zest.mindforgeai.client.ai.chat.dto.ToolTraceItem;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ChatConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.ChatMessageMapper;
import com.zest.mindforgeai.mapper.ChatMessageToolTraceMapper;
import com.zest.mindforgeai.mapper.ChatSourceMapper;
import com.zest.mindforgeai.mapper.ConversationMapper;
import com.zest.mindforgeai.mapper.DocumentChunkMapper;
import com.zest.mindforgeai.mapper.DocumentMapper;
import com.zest.mindforgeai.pojo.dto.RagFeedbackDTO;
import com.zest.mindforgeai.pojo.dto.RagSearchDTO;
import com.zest.mindforgeai.pojo.dto.SendMessageDTO;
import com.zest.mindforgeai.pojo.entity.ChatMessage;
import com.zest.mindforgeai.pojo.entity.ChatMessageToolTrace;
import com.zest.mindforgeai.pojo.entity.ChatSource;
import com.zest.mindforgeai.pojo.entity.Conversation;
import com.zest.mindforgeai.pojo.entity.DocumentChunk;
import com.zest.mindforgeai.pojo.entity.KnowledgeBase;
import com.zest.mindforgeai.pojo.entity.Document;
import com.zest.mindforgeai.pojo.vo.ChatToolTraceVO;
import com.zest.mindforgeai.pojo.vo.RagSearchVO;
import com.zest.mindforgeai.pojo.vo.SearchHitVO;
import com.zest.mindforgeai.pojo.vo.SendMessageResultVO;
import com.zest.mindforgeai.pojo.vo.SourceVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.ChatService;
import com.zest.mindforgeai.service.ConversationService;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 对话与 RAG 实现。
 *
 * @author crx
 * @since 2026-10-08
 */
@Slf4j
@Service
public class ChatServiceImpl implements ChatService {

    private final ConversationService conversationService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final AiServiceClient aiClient;
    private final ChatMessageMapper messageMapper;
    private final ChatMessageToolTraceMapper toolTraceMapper;
    private final ChatSourceMapper sourceMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final ConversationMapper conversationMapper;
    private final AuditService auditService;
    private final AiQuotaService aiQuotaService;
    private final ObjectMapper objectMapper;

    public ChatServiceImpl(ConversationService conversationService,
                           KnowledgeBaseService knowledgeBaseService,
                           AiServiceClient aiClient,
                           ChatMessageMapper messageMapper,
                           ChatMessageToolTraceMapper toolTraceMapper,
                           ChatSourceMapper sourceMapper,
                           DocumentMapper documentMapper,
                           DocumentChunkMapper chunkMapper,
                           ConversationMapper conversationMapper,
                           AuditService auditService,
                           AiQuotaService aiQuotaService,
                           ObjectMapper objectMapper) {
        this.conversationService = conversationService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.aiClient = aiClient;
        this.messageMapper = messageMapper;
        this.toolTraceMapper = toolTraceMapper;
        this.sourceMapper = sourceMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.conversationMapper = conversationMapper;
        this.auditService = auditService;
        this.aiQuotaService = aiQuotaService;
        this.objectMapper = objectMapper;
    }

    /**
     * 发消息。
     * <p>
     * <b>刻意不把整段逻辑包在一个事务里</b> —— 调用 AI 服务最长要等 120 秒，
     * 一个 120 秒的数据库事务会把连接池占死，几个人同时提问就能拖垮整个服务。
     * <p>
     * 所以拆成三段：
     * <ol>
     *   <li>存用户消息（短事务）</li>
     *   <li>调 AI 服务（<b>无事务</b>）</li>
     *   <li>存助手消息 + 引用（短事务）</li>
     * </ol>
     * 代价是「AI 调用失败时，用户消息已经落库了」—— 但这符合直觉：
     * 用户确实发过这条消息，前端刷新后能看到，只是没有回答。
     */
    @Override
    public SendMessageResultVO sendMessage(Long conversationId, SendMessageDTO dto) {
        Conversation conversation = requireChattable(conversationId);
        Long userId = SecurityUtils.getUserId();
        Long kbId = conversation.getKnowledgeBaseId();

        // 配额在落库【之前】扣：额度用完时不该留下一条「用户说了话但永远没有回答」的消息
        aiQuotaService.consume(AiQuotaScene.CHAT, userId);

        // ① 存用户消息
        saveMessage(conversationId, userId, ChatConstants.ROLE_USER, dto.getMessage(), null);

        // ② 取最近几轮历史（在存完用户消息之后取，这样上下文是完整的）
        List<HistoryItem> history = loadHistory(conversationId);

        // ③ 调 AI 服务 —— 这一步不占数据库事务
        boolean enableAgent = Boolean.TRUE.equals(dto.getEnableAgent());
        String effectiveKbIds = resolveEffectiveKbIds(kbId, enableAgent);
        ChatResponse data = aiClient.chat(new ChatRequest(
                String.valueOf(userId),
                effectiveKbIds,
                String.valueOf(conversationId),
                dto.getMessage(),
                dto.getTopK(),
                Boolean.TRUE.equals(dto.getEnableRerank()),
                dto.getPromptId(),
                history,
                enableAgent));

        // ④ 存助手消息 + 引用（含 Agent 工具调度轨迹独立垂直分表持久化，主表 tool_trace_json 存 null 避免 InnoDB 溢出页）
        List<ChatToolTraceVO> toolTrace = toToolTraceVOs(data.toolTrace());
        Long assistantId = saveMessage(conversationId, userId, ChatConstants.ROLE_ASSISTANT,
                data.answer(), conversation.getModelName(), null);
        saveToolTraces(assistantId, toolTrace);
        List<SourceVO> sources = saveSources(assistantId, data.sources());

        // ⑤ 会话的 updated_at 要更新，否则列表排序不对
        touchConversation(conversationId);

        log.info("[method=sendMessage] 对话完成 conversationId={} 用户消息 {} 字，回答 {} 字，引用 {} 条，工具轨迹 {} 条",
                conversationId, dto.getMessage().length(),
                data.answer() == null ? 0 : data.answer().length(), sources.size(), toolTrace.size());

        return buildSendMessageResult(assistantId, data, sources, toolTrace);
    }

    private String resolveEffectiveKbIds(Long kbId, boolean enableAgent) {
        return kbId != null
                ? knowledgeBaseService.resolveDualTrackKbIds(kbId)
                : (enableAgent ? knowledgeBaseService.resolveSearchScopeKbIds(null) : null);
    }

    private SendMessageResultVO buildSendMessageResult(Long assistantId,
                                                       ChatResponse data,
                                                       List<SourceVO> sources,
                                                       List<ChatToolTraceVO> toolTrace) {
        SendMessageResultVO result = new SendMessageResultVO();
        result.setMessageId(String.valueOf(assistantId));
        result.setAnswer(data.answer());
        result.setSources(sources);
        if (!toolTrace.isEmpty()) {
            result.setToolTrace(toolTrace);
        }
        result.setHasContext(data.hasContext());
        result.setHasAnswer(data.hasAnswer());
        return result;
    }

    @Override
    public void checkStreamable(Long conversationId) {
        // 目的是让「会话不存在」「额度用完」这类错误在【开流之前】就能返回
        // 正常的 HTTP 状态码（见接口上的说明）。
        // 配额必须在这里扣：流一旦开始，响应头就发出去了，只能返回 200 + error 事件，
        // 前端拿到 200 就无法区分「限流」和「模型出错」。
        requireChattable(conversationId);
        aiQuotaService.consume(AiQuotaScene.CHAT, SecurityUtils.getUserId());
    }

    @Override
    public void chatStream(Long conversationId, SendMessageDTO dto, ChatStreamHandler handler) {
        Conversation conversation = requireChattable(conversationId);
        Long userId = SecurityUtils.getUserId();
        Long kbId = conversation.getKnowledgeBaseId();

        // ① 存用户消息 —— 和同步版一致：先落库再调 AI。
        //    这样即使 AI 全程失败，用户刷新后也看得到自己发过什么。
        saveMessage(conversationId, userId, ChatConstants.ROLE_USER, dto.getMessage(), null);

        // ② 取历史（在存完用户消息之后取，上下文才完整）
        List<HistoryItem> history = loadHistory(conversationId);

        // ③ 累积器与事件桥接：由 ChatStreamBridge 管理状态流转与最终落库
        boolean enableAgent = Boolean.TRUE.equals(dto.getEnableAgent());
        String effectiveKbIds = resolveEffectiveKbIds(kbId, enableAgent);

        com.zest.mindforgeai.client.ai.chat.ChatStreamHandler bridge = new ChatStreamBridge(
                conversationId, userId, conversation.getModelName(), handler);

        aiClient.chatStream(new ChatRequest(
                String.valueOf(userId),
                effectiveKbIds,
                String.valueOf(conversationId),
                dto.getMessage(),
                dto.getTopK(),
                Boolean.TRUE.equals(dto.getEnableRerank()),
                dto.getPromptId(),
                history,
                enableAgent), bridge);
    }

    private class ChatStreamBridge implements com.zest.mindforgeai.client.ai.chat.ChatStreamHandler {
        private final Long conversationId;
        private final Long userId;
        private final String modelName;
        private final ChatStreamHandler handler;
        private final List<RagSource> collected = new ArrayList<>();
        private final List<ChatToolTraceVO> collectedTraces = new ArrayList<>();
        private final Map<String, ChatToolTraceVO> traceByCallId = new HashMap<>();
        private final StringBuilder streamed = new StringBuilder();

        ChatStreamBridge(Long conversationId, Long userId, String modelName, ChatStreamHandler handler) {
            this.conversationId = conversationId;
            this.userId = userId;
            this.modelName = modelName;
            this.handler = handler;
        }

        @Override
        public void onSources(List<RagSource> sources,
                              boolean hasContext, boolean contextTruncated) {
            collected.clear();
            if (sources != null) {
                collected.addAll(sources);
            }
            handler.onSources(toSourceVOs(sources), hasContext, contextTruncated);
        }

        @Override
        public void onToolCall(String callId, String toolName, String displayName,
                               String toolType, Map<String, Object> arguments, Integer step) {
            String safeCallId = StringUtils.hasText(callId) ? callId.trim() : ("call_" + (collectedTraces.size() + 1));
            ChatToolTraceVO trace = new ChatToolTraceVO()
                    .setCallId(safeCallId)
                    .setToolName(toolName)
                    .setDisplayName(StringUtils.hasText(displayName) ? displayName : toolName)
                    .setToolType(StringUtils.hasText(toolType) ? toolType : "BUILTIN")
                    .setArguments(arguments != null ? arguments : Map.of())
                    .setStep(Objects.requireNonNullElse(step, 1))
                    .setStatus("running");
            collectedTraces.add(trace);
            traceByCallId.put(safeCallId, trace);
            if (StringUtils.hasText(callId)) {
                traceByCallId.put(callId.trim(), trace);
            }
            handler.onToolCall(safeCallId, toolName, displayName, toolType, arguments, step);
        }

        @Override
        public void onToolResult(String callId, String toolName, String displayName,
                                 boolean success, int durationMs, String summary, Integer step) {
            String trimmedCallId = StringUtils.hasText(callId) ? callId.trim() : null;
            ChatToolTraceVO trace = trimmedCallId != null ? traceByCallId.get(trimmedCallId) : null;
            if (trace == null && !collectedTraces.isEmpty()) {
                for (int i = collectedTraces.size() - 1; i >= 0; i--) {
                    ChatToolTraceVO candidate = collectedTraces.get(i);
                    if (Objects.equals(candidate.getToolName(), toolName) && "running".equalsIgnoreCase(candidate.getStatus())) {
                        trace = candidate;
                        break;
                    }
                }
            }
            if (trace == null) {
                String safeCallId = trimmedCallId != null ? trimmedCallId : ("call_" + (collectedTraces.size() + 1));
                trace = new ChatToolTraceVO()
                        .setCallId(safeCallId)
                        .setToolName(toolName)
                        .setDisplayName(StringUtils.hasText(displayName) ? displayName : toolName)
                        .setToolType("BUILTIN")
                        .setArguments(Map.of())
                        .setStep(Objects.requireNonNullElse(step, 1));
                collectedTraces.add(trace);
                traceByCallId.put(safeCallId, trace);
            }
            trace.setStatus(success ? "success" : "error")
                    .setDurationMs(durationMs)
                    .setSummary(summary);
            handler.onToolResult(trace.getCallId(), toolName, displayName, success, durationMs, summary, step);
        }

        @Override
        public void onDelta(String text) {
            streamed.append(text);
            handler.onDelta(text);
        }

        @Override
        public void onDone(String fullAnswer, boolean hasAnswer) {
            onDone(fullAnswer, hasAnswer, List.of());
        }

        @Override
        public void onDone(String fullAnswer, boolean hasAnswer, List<ToolTraceItem> doneTraces) {
            String answer = fullAnswer != null ? fullAnswer : streamed.toString();

            // 双保险：若 stream 过程中未收到实时 tool_call/tool_result 事件，以 done 携带的完整轨迹兜底
            if (collectedTraces.isEmpty() && doneTraces != null && !doneTraces.isEmpty()) {
                collectedTraces.addAll(toToolTraceVOs(doneTraces));
            } else if (doneTraces != null && !doneTraces.isEmpty()) {
                mergeDoneTraces(doneTraces);
            }

            // 兜底保护：确保所有持久化的工具轨迹不会以 running 悬挂状态入库（避免历史回放卡在加载动画）
            for (ChatToolTraceVO trace : collectedTraces) {
                if ("running".equalsIgnoreCase(trace.getStatus())) {
                    trace.setStatus("error").setSummary("执行中断未返回结果");
                }
            }

            Long assistantId = saveMessage(conversationId, userId,
                    ChatConstants.ROLE_ASSISTANT, answer, modelName,
                    null);
            saveToolTraces(assistantId, collectedTraces);
            List<SourceVO> sources = saveSources(assistantId, collected);
            touchConversation(conversationId);

            log.info("[method=chatStream] 流式对话完成 conversationId={} 回答 {} 字，引用 {} 条，工具轨迹 {} 条",
                    conversationId, answer.length(), sources.size(), collectedTraces.size());

            handler.onDone(String.valueOf(assistantId), answer, hasAnswer, collectedTraces);
        }

        private void mergeDoneTraces(List<ToolTraceItem> doneTraces) {
            Map<String, ChatToolTraceVO> existingMap = new HashMap<>();
            for (ChatToolTraceVO trace : collectedTraces) {
                if (StringUtils.hasText(trace.getCallId())) {
                    existingMap.put(trace.getCallId(), trace);
                }
            }
            for (ToolTraceItem item : doneTraces) {
                String callId = item.callId();
                if (StringUtils.hasText(callId) && existingMap.containsKey(callId)) {
                    ChatToolTraceVO trace = existingMap.get(callId);
                    if ("running".equalsIgnoreCase(trace.getStatus())) {
                        trace.setStatus(Boolean.FALSE.equals(item.success()) ? "error" : "success");
                    }
                    if (trace.getDurationMs() == null || trace.getDurationMs() == 0) {
                        trace.setDurationMs(item.durationMs());
                    }
                    if (!StringUtils.hasText(trace.getSummary())) {
                        trace.setSummary(item.summary());
                    }
                    if (trace.getArguments() == null || trace.getArguments().isEmpty()) {
                        trace.setArguments(item.arguments() != null ? item.arguments() : Map.of());
                    }
                } else {
                    collectedTraces.add(new ChatToolTraceVO()
                            .setCallId(StringUtils.hasText(item.callId()) ? item.callId() : ("call_" + (collectedTraces.size() + 1)))
                            .setToolName(item.toolName())
                            .setDisplayName(StringUtils.hasText(item.displayName()) ? item.displayName() : item.toolName())
                            .setToolType(StringUtils.hasText(item.toolType()) ? item.toolType() : "BUILTIN")
                            .setArguments(item.arguments() != null ? item.arguments() : Map.of())
                            .setStep(Objects.requireNonNullElse(item.step(), 1))
                            .setStatus(Boolean.FALSE.equals(item.success()) ? "error" : "success")
                            .setDurationMs(item.durationMs())
                            .setSummary(item.summary()));
                }
            }
        }

        @Override
        public void onError(int code, String message) {
            log.warn("[method=chatStream] 流式对话出错 conversationId={} code={} message={}（已输出 {} 字，未落库）",
                    conversationId, code, message, streamed.length());
            handler.onError(code, message);
        }
    }

    @Override
    public RagSearchVO search(RagSearchDTO dto) {
        // knowledgeBaseId 可以【不传】= 搜「我的全部知识库 + 官方智库」。
        // 传了就必须是我有权访问的（私有库本人 或 官方全局智库），否则 404。
        Long kbId = null;
        if (StringUtils.hasText(dto.getKnowledgeBaseId())) {
            kbId = parseRequiredId(dto.getKnowledgeBaseId(), "知识库 id");
            knowledgeBaseService.getAccessible(kbId);
        }

        String effectiveKbIds = knowledgeBaseService.resolveSearchScopeKbIds(kbId);

        RagSearchVO vo = new RagSearchVO();
        if (!StringUtils.hasText(effectiveKbIds)) {
            // 一个可搜的库都没有（比如新用户还没建库、官方智库也没配）——
            // 直接返回空结果，别白调一次 AI 服务（那要花一次嵌入的钱）
            vo.setResults(List.of());
            vo.setReranked(false);
            vo.setSearchedKbCount(0);
            return vo;
        }

        // 检索不是 LLM 生成，但 query embedding / rerank 仍是按量计费的外部调用。
        // 之前这里没有配额，脚本可以按 IP 限流上限无限刷 —— 现在纳入统一闸门。
        aiQuotaService.consume(AiQuotaScene.RAG_SEARCH, SecurityUtils.getUserId());

        SearchResponse data = aiClient.search(new SearchRequest(
                String.valueOf(SecurityUtils.getUserId()),
                effectiveKbIds,
                dto.getQuery(),
                dto.getTopK(),
                Boolean.TRUE.equals(dto.getEnableRerank())));

        vo.setResults(toSearchHits(data.results()));
        vo.setReranked(Boolean.TRUE.equals(data.reranked()));
        vo.setSearchedKbCount(effectiveKbIds.split(",").length);
        return vo;
    }

    /**
     * 检索结果 → 搜索页的 VO。
     * <p>
     * 和 {@link #toSourceVOs} 的差别：<b>带正文</b>，并且带来源知识库名
     * （跨库检索时必须知道这条来自哪个库）。
     * <p>
     * 与聊天引用一样，悬空引用（向量库有、MySQL 里分块已被重处理删掉）直接跳过 ——
     * 总比让前端点进去报 404 好。
     */
    private List<SearchHitVO> toSearchHits(List<RagSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return List.of();
        }

        List<Long> documentIds = extractDistinctDocumentIds(sources);
        Map<Long, Document> docMap = loadDocumentsByIds(documentIds);
        Map<String, Long> chunkIdMap = loadChunkIdMap(documentIds);
        Map<Long, KnowledgeBase> kbMap = loadKnowledgeBases(docMap);

        List<SearchHitVO> hits = new ArrayList<>(sources.size());
        for (RagSource src : sources) {
            SearchHitVO hit = buildSearchHit(src, docMap, chunkIdMap, kbMap);
            if (hit != null) {
                hits.add(hit);
            }
        }
        return hits;
    }

    private SearchHitVO buildSearchHit(RagSource src,
                                       Map<Long, Document> docMap,
                                       Map<String, Long> chunkIdMap,
                                       Map<Long, KnowledgeBase> kbMap) {
        Long documentId = parseLong(src.documentId());
        Document doc = documentId == null ? null : docMap.get(documentId);
        if (doc == null) {
            log.warn("[method=toSearchHits] 检索命中的文档不存在或已删除（documentId={}），已跳过", src.documentId());
            return null;
        }

        Long chunkId = chunkIdMap.get(chunkKey(documentId, src.chunkIndex()));
        if (chunkId == null) {
            log.warn("[method=toSearchHits] 找不到对应的分块（documentId={} chunkIndex={}），已跳过",
                    documentId, src.chunkIndex());
            return null;
        }

        SearchHitVO hit = new SearchHitVO();
        hit.setDocumentId(String.valueOf(documentId));
        hit.setDocumentName(doc.getFileName());
        hit.setChunkId(String.valueOf(chunkId));
        hit.setChunkIndex(src.chunkIndex());
        // 与聊天引用保持一致：pageNo 取 chunkIndex（分块序号即页码口径）
        hit.setPageNo(src.chunkIndex());
        hit.setContent(src.content());
        hit.setScore(src.score());

        KnowledgeBase kb = doc.getKnowledgeBaseId() == null ? null : kbMap.get(doc.getKnowledgeBaseId());
        if (kb != null) {
            hit.setKnowledgeBaseId(String.valueOf(kb.getId()));
            hit.setKnowledgeBaseName(kb.getName());
            hit.setFromSystemKb(Integer.valueOf(1).equals(kb.getIsSystem()));
        } else if (doc.getKnowledgeBaseId() != null) {
            // 知识库被删了（逻辑删）但文档还在 —— 标出 id 与名字缺失，别塞假名字
            hit.setKnowledgeBaseId(String.valueOf(doc.getKnowledgeBaseId()));
            hit.setFromSystemKb(false);
        }
        return hit;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void feedback(RagFeedbackDTO dto) {
        Long messageId = parseRequiredId(dto.getMessageId(), "消息 id");
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null) {
            throw new BizException(ErrorCode.MESSAGE_NOT_FOUND);
        }

        // 只能给自己的消息打分；不是自己的报「不存在」，不报 403
        if (!Objects.equals(message.getUserId(), SecurityUtils.getUserId())) {
            log.warn("用户 {} 试图给不属于自己的消息 {} 打分",
                    SecurityUtils.getUserId(), messageId);
            throw new BizException(ErrorCode.MESSAGE_NOT_FOUND);
        }

        // 只有助手消息能打分 —— 给自己的提问打分没有意义
        if (!ChatConstants.ROLE_ASSISTANT.equals(message.getRole())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "只能对回答进行评价");
        }

        // 重复提交覆盖上一次 —— 一条消息只保留一个反馈
        messageMapper.update(null, Wrappers.<ChatMessage>lambdaUpdate()
                .eq(ChatMessage::getId, messageId)
                .set(ChatMessage::getRating, dto.getRating())
                .set(ChatMessage::getFeedbackReason, dto.getReason())
                .set(ChatMessage::getFeedbackAt, LocalDateTime.now()));

        auditService.recordSuccess(AuditConstants.ACTION_RAG_FEEDBACK,
                AuditConstants.RESOURCE_CONVERSATION, String.valueOf(message.getConversationId()),
                Map.of("messageId", dto.getMessageId(),
                       "rating", dto.getRating()));
    }

    // ---------- 内部 ----------

    /**
     * 校验会话可用于提问：存在、属于当前用户、关联了知识库。
     * <p>
     * 同步版和流式版<b>共用</b>这一处判断 —— 两边各写一份的话，
     * 迟早出现「同步报 409、流式却已经开始调模型了」这种差异，很难查。
     */
    private Conversation requireChattable(Long conversationId) {
        return conversationService.requireOwned(conversationId);
    }

    private Long saveMessage(Long conversationId, Long userId, String role,
                             String content, String modelName) {
        return saveMessage(conversationId, userId, role, content, modelName, null);
    }

    private Long saveMessage(Long conversationId, Long userId, String role,
                             String content, String modelName, String toolTraceJson) {
        ChatMessage message = new ChatMessage()
                .setConversationId(conversationId)
                .setUserId(userId)
                .setRole(role)
                .setContent(content == null ? "" : content)
                .setModelName(modelName)
                .setToolTraceJson(toolTraceJson)
                .setCreatedAt(LocalDateTime.now());
        messageMapper.insert(message);
        return message.getId();
    }

    private List<ChatToolTraceVO> toToolTraceVOs(List<ToolTraceItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<ChatToolTraceVO> list = new ArrayList<>(items.size());
        for (ToolTraceItem item : items) {
            list.add(new ChatToolTraceVO()
                    .setCallId(StringUtils.hasText(item.callId()) ? item.callId() : ("call_" + (list.size() + 1)))
                    .setToolName(item.toolName())
                    .setDisplayName(StringUtils.hasText(item.displayName()) ? item.displayName() : item.toolName())
                    .setToolType(StringUtils.hasText(item.toolType()) ? item.toolType() : "BUILTIN")
                    .setArguments(item.arguments() != null ? item.arguments() : Map.of())
                    .setStep(Objects.requireNonNullElse(item.step(), 1))
                    .setStatus(Boolean.FALSE.equals(item.success()) ? "error" : "success")
                    .setDurationMs(item.durationMs())
                    .setSummary(item.summary()));
        }
        return list;
    }

    private String serializeToolTrace(List<ChatToolTraceVO> traceList) {
        if (traceList == null || traceList.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(traceList);
        } catch (JsonProcessingException e) {
            log.warn("序列化 Agent 工具调度轨迹失败，本次不落库轨迹：{}", e.getMessage());
            return null;
        }
    }

    private void saveToolTraces(Long messageId, List<ChatToolTraceVO> traces) {
        if (messageId == null || traces == null || traces.isEmpty()) {
            return;
        }
        int order = 1;
        for (ChatToolTraceVO trace : traces) {
            ChatMessageToolTrace entity = new ChatMessageToolTrace();
            entity.setMessageId(messageId);
            String toolName = StringUtils.hasText(trace.getToolName()) ? trace.getToolName() : trace.getName();
            entity.setToolName(truncateSummary(toolName != null ? toolName : "unknown_tool", 64));
            entity.setDisplayName(truncateSummary(trace.getDisplayName(), 64));
            String status = trace.getStatus();
            if ("error".equalsIgnoreCase(status)) {
                status = "failed";
            } else if (!StringUtils.hasText(status)) {
                status = "success";
            }
            entity.setToolStatus(truncateSummary(status, 20));

            String inputStr = trace.getInput();
            if (!StringUtils.hasText(inputStr) && trace.getArguments() != null && !trace.getArguments().isEmpty()) {
                try {
                    inputStr = objectMapper.writeValueAsString(trace.getArguments());
                } catch (Exception ignore) {
                    inputStr = String.valueOf(trace.getArguments());
                }
            }
            entity.setInputSummary(truncateSummary(inputStr, 200));

            String outputStr = StringUtils.hasText(trace.getOutputSummary()) ? trace.getOutputSummary() : trace.getSummary();
            entity.setOutputSummary(truncateSummary(outputStr, 300));

            entity.setCostMs(trace.getCostMs() != null ? trace.getCostMs() : (trace.getDurationMs() != null ? trace.getDurationMs() : 0));
            entity.setStepOrder(trace.getStep() != null ? trace.getStep() : order);
            entity.setCreatedAt(LocalDateTime.now());
            toolTraceMapper.insert(entity);
            order++;
        }
    }

    private String truncateSummary(String text, int maxLength) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    /**
     * 取最近几轮历史，转成 AI 服务要的格式（时间正序）。
     * <p>
     * 先倒序取 N 条再翻回来 —— 直接正序取会拿到「最早的几条」，
     * 那对多轮对话没用。
     */
    private List<HistoryItem> loadHistory(Long conversationId) {
        int limit = ChatConstants.MAX_HISTORY_ROUNDS * 2;

        List<ChatMessage> recent = messageMapper.selectList(
                Wrappers.<ChatMessage>lambdaQuery()
                        .eq(ChatMessage::getConversationId, conversationId)
                        .in(ChatMessage::getRole, List.of(ChatConstants.ROLE_USER,
                                ChatConstants.ROLE_ASSISTANT))
                        .orderByDesc(ChatMessage::getId)
                        .last("LIMIT " + limit));

        if (recent.isEmpty()) {
            return List.of();
        }
        Collections.reverse(recent);

        // AI 服务那边只认 user / assistant（小写）
        return recent.stream()
                .map(m -> new HistoryItem(
                        ChatConstants.ROLE_USER.equals(m.getRole()) ? "user" : "assistant",
                        m.getContent()))
                .toList();
    }

    /**
     * 存引用来源，同时返回给前端的 VO。
     * <p>
     * 一次查出涉及的文档名，避免逐条查 document。
     */
    private List<SourceVO> saveSources(Long messageId, List<RagSource> sources) {
        List<SourceVO> result = toSourceVOs(sources);

        for (SourceVO vo : result) {
            sourceMapper.insert(new ChatSource()
                    .setMessageId(messageId)
                    .setDocumentId(Long.valueOf(vo.getDocumentId()))
                    .setChunkId(Long.valueOf(vo.getChunkId()))
                    .setPageNo(vo.getPageNo())
                    .setRelevanceScore(vo.getScore() == null
                            ? null : BigDecimal.valueOf(vo.getScore()))
                    .setSourceTitle(vo.getDocumentName())
                    .setCreatedAt(LocalDateTime.now()));
        }
        return result;
    }

    /**
     * 把 AI 服务返回的引用转成 VO（顺带补上文档名）。
     * <p>
     * <b>⚠️ 这里有个字段语义的坑，别想当然：</b>
     * AI 服务返回的 {@code chunkId} <b>不是</b> {@code document_chunk.id}，
     * 而是向量库里的 {@code vector_id}，形如 {@code doc46-chunk0}。
     * <p>
     * 原因是时序：Python 向量化的时候，{@code document_chunk.id} 还没生成
     * （那是 Java 批量插入之后才有的），所以它只能用
     * {@code doc{documentId}-chunk{chunkIndex}} 当外部标识。
     * <p>
     * 但 {@code chat_source.chunk_id} 要指向 {@code document_chunk} 表，
     * 而且前端要拿它调 {@code GET /api/app/chunks/{id}} 取原文 ——
     * 存 vector_id 的话那个接口查不到东西。
     * 所以这里用 {@code (documentId, chunkIndex)} 反查真正的分块 id。
     */
    private List<SourceVO> toSourceVOs(List<RagSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return List.of();
        }

        List<Long> documentIds = extractDistinctDocumentIds(sources);
        Map<Long, Document> docMap = loadDocumentsByIds(documentIds);
        Map<String, Long> chunkIdMap = loadChunkIdMap(documentIds);

        List<SourceVO> result = new ArrayList<>(sources.size());
        for (RagSource src : sources) {
            SourceVO sourceVO = buildSourceVO(src, docMap, chunkIdMap);
            if (sourceVO != null) {
                result.add(sourceVO);
            }
        }
        return result;
    }

    private SourceVO buildSourceVO(RagSource src,
                                   Map<Long, Document> docMap,
                                   Map<String, Long> chunkIdMap) {
        Long documentId = parseLong(src.documentId());
        if (documentId == null) {
            log.warn("[method=toSourceVOs] AI 服务返回的引用缺少 documentId，已跳过：{}", src);
            return null;
        }
        Document doc = docMap.get(documentId);
        if (doc == null) {
            log.warn("[method=toSourceVOs] 引用所属文档不存在或已删除（documentId={}），已跳过", documentId);
            return null;
        }

        Long chunkId = chunkIdMap.get(chunkKey(documentId, src.chunkIndex()));
        if (chunkId == null) {
            // 分块可能刚被重处理过（先删后插），向量库还是旧的 —— 这种悬空引用直接跳过，
            // 总比让前端点进去报 404 好
            log.warn("[method=toSourceVOs] 找不到对应的分块（documentId={} chunkIndex={} vectorId={}），已跳过",
                    documentId, src.chunkIndex(), src.chunkId());
            return null;
        }

        ChatSource source = new ChatSource()
                .setDocumentId(documentId)
                .setChunkId(chunkId)
                .setPageNo(src.chunkIndex())
                .setRelevanceScore(src.score() == null
                        ? null : BigDecimal.valueOf(src.score()));

        return SourceVO.of(source, doc.getFileName());
    }

    private List<Long> extractDistinctDocumentIds(List<RagSource> sources) {
        return sources.stream()
                .map(s -> parseLong(s.documentId()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private Map<Long, Document> loadDocumentsByIds(List<Long> documentIds) {
        if (documentIds.isEmpty()) {
            return Map.of();
        }
        return documentMapper.selectList(Wrappers.<Document>lambdaQuery()
                .select(Document::getId, Document::getFileName, Document::getKnowledgeBaseId)
                .in(Document::getId, documentIds))
                .stream()
                .collect(Collectors.toMap(Document::getId, d -> d, (a, b) -> a));
    }

    private Map<String, Long> loadChunkIdMap(List<Long> documentIds) {
        if (documentIds.isEmpty()) {
            return Map.of();
        }
        return chunkMapper.selectList(Wrappers.<DocumentChunk>lambdaQuery()
                .select(DocumentChunk::getId, DocumentChunk::getDocumentId,
                        DocumentChunk::getChunkIndex)
                .in(DocumentChunk::getDocumentId, documentIds))
                .stream()
                .collect(Collectors.toMap(
                        c -> chunkKey(c.getDocumentId(), c.getChunkIndex()),
                        DocumentChunk::getId,
                        (a, b) -> a));
    }

    private Map<Long, KnowledgeBase> loadKnowledgeBases(Map<Long, Document> docMap) {
        Set<Long> kbIds = docMap.values().stream()
                .map(Document::getKnowledgeBaseId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (kbIds.isEmpty()) {
            return Map.of();
        }
        return knowledgeBaseService.listByIds(kbIds).stream()
                .collect(Collectors.toMap(KnowledgeBase::getId, kb -> kb, (a, b) -> a));
    }

    /** 分块在「文档 + 序号」维度上的唯一键，用来把向量库的引用映射回数据库 id */
    private String chunkKey(Long documentId, Integer chunkIndex) {
        return documentId + ":" + (chunkIndex == null ? -1 : chunkIndex);
    }

    /** 会话列表按 updated_at 排序，所以每次对话后要把它顶上去 */
    private void touchConversation(Long conversationId) {
        conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                .eq(Conversation::getId, conversationId)
                .set(Conversation::getUpdatedAt, LocalDateTime.now()));
    }

    private Long parseRequiredId(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, fieldName + " 不能为空");
        }
        try {
            long id = Long.parseLong(value.trim());
            if (id <= 0) {
                throw new BizException(ErrorCode.PARAM_INVALID, fieldName + " 格式不正确");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, fieldName + " 格式不正确");
        }
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            log.warn("AI 服务返回的 id 不是数字：{}", value);
            return null;
        }
    }

}
