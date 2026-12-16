package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.client.ai.chat.dto.ChatRequest;
import com.zest.mindforgeai.client.ai.chat.dto.ChatResponse;
import com.zest.mindforgeai.client.ai.chat.dto.HistoryItem;
import com.zest.mindforgeai.client.ai.chat.dto.SearchRequest;
import com.zest.mindforgeai.client.ai.chat.dto.SearchResponse;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ChatConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.ChatMessageMapper;
import com.zest.mindforgeai.pojo.dto.RagFeedbackDTO;
import com.zest.mindforgeai.pojo.dto.RagSearchDTO;
import com.zest.mindforgeai.pojo.dto.SendMessageDTO;
import com.zest.mindforgeai.pojo.entity.ChatMessage;
import com.zest.mindforgeai.pojo.entity.Conversation;
import com.zest.mindforgeai.pojo.vo.ChatToolTraceVO;
import com.zest.mindforgeai.pojo.vo.RagSearchVO;
import com.zest.mindforgeai.pojo.vo.SendMessageResultVO;
import com.zest.mindforgeai.pojo.vo.SourceVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.ChatService;
import com.zest.mindforgeai.service.ConversationService;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import com.zest.mindforgeai.service.support.chat.ChatMessageStore;
import com.zest.mindforgeai.service.support.chat.ChatStreamBridge;
import com.zest.mindforgeai.service.support.chat.ChatToolTraceStore;
import com.zest.mindforgeai.service.support.chat.RagSourceResolver;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
    private final ChatMessageStore messageStore;
    private final RagSourceResolver ragSourceResolver;
    private final ChatToolTraceStore toolTraceStore;
    private final AuditService auditService;
    private final AiQuotaService aiQuotaService;

    public ChatServiceImpl(ConversationService conversationService,
                           KnowledgeBaseService knowledgeBaseService,
                           AiServiceClient aiClient,
                           ChatMessageMapper messageMapper,
                           ChatMessageStore messageStore,
                           RagSourceResolver ragSourceResolver,
                           ChatToolTraceStore toolTraceStore,
                           AuditService auditService,
                           AiQuotaService aiQuotaService) {
        this.conversationService = conversationService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.aiClient = aiClient;
        this.messageMapper = messageMapper;
        this.messageStore = messageStore;
        this.ragSourceResolver = ragSourceResolver;
        this.toolTraceStore = toolTraceStore;
        this.auditService = auditService;
        this.aiQuotaService = aiQuotaService;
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
        messageStore.save(conversationId, userId, ChatConstants.ROLE_USER, dto.getMessage(), null);

        // ② 取最近几轮历史（在存完用户消息之后取，这样上下文是完整的）
        List<HistoryItem> history = messageStore.loadHistory(conversationId);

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
        List<ChatToolTraceVO> toolTrace = toolTraceStore.toVOs(data.toolTrace());
        Long assistantId = messageStore.save(conversationId, userId, ChatConstants.ROLE_ASSISTANT,
                data.answer(), conversation.getModelName());
        toolTraceStore.save(assistantId, toolTrace);
        List<SourceVO> sources = ragSourceResolver.saveSources(assistantId, data.sources());

        // ⑤ 会话的 updated_at 要更新，否则列表排序不对
        messageStore.touch(conversationId);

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
        messageStore.save(conversationId, userId, ChatConstants.ROLE_USER, dto.getMessage(), null);

        // ② 取历史（在存完用户消息之后取，上下文才完整）
        List<HistoryItem> history = messageStore.loadHistory(conversationId);

        // ③ 事件桥接：由 ChatStreamBridge 累积流式事件并在 done 时统一落库
        boolean enableAgent = Boolean.TRUE.equals(dto.getEnableAgent());
        String effectiveKbIds = resolveEffectiveKbIds(kbId, enableAgent);

        aiClient.chatStream(new ChatRequest(
                String.valueOf(userId),
                effectiveKbIds,
                String.valueOf(conversationId),
                dto.getMessage(),
                dto.getTopK(),
                Boolean.TRUE.equals(dto.getEnableRerank()),
                dto.getPromptId(),
                history,
                enableAgent),
                new ChatStreamBridge(conversationId, userId, conversation.getModelName(),
                        handler, messageStore, toolTraceStore, ragSourceResolver));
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

        vo.setResults(ragSourceResolver.toSearchHits(data.results()));
        vo.setReranked(Boolean.TRUE.equals(data.reranked()));
        vo.setSearchedKbCount(effectiveKbIds.split(",").length);
        return vo;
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


}
