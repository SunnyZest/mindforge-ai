package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ChatConstants;
import com.zest.mindforgeai.common.query.SortSupport;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.constant.RecycleResourceType;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.ChatMessageMapper;
import com.zest.mindforgeai.mapper.ChatMessageToolTraceMapper;
import com.zest.mindforgeai.mapper.ChatSourceMapper;
import com.zest.mindforgeai.mapper.ConversationMapper;
import com.zest.mindforgeai.pojo.dto.CreateConversationDTO;
import com.zest.mindforgeai.pojo.entity.ChatMessage;
import com.zest.mindforgeai.pojo.entity.ChatMessageToolTrace;
import com.zest.mindforgeai.pojo.entity.ChatSource;
import com.zest.mindforgeai.pojo.entity.Conversation;
import com.zest.mindforgeai.pojo.vo.ChatToolTraceVO;
import com.zest.mindforgeai.pojo.vo.ConversationDetailVO;
import com.zest.mindforgeai.pojo.vo.ConversationVO;
import com.zest.mindforgeai.pojo.vo.MessageVO;
import com.zest.mindforgeai.pojo.vo.PageResultVO;
import com.zest.mindforgeai.pojo.vo.SourceVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.ConversationService;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import com.zest.mindforgeai.service.RecycleBinService;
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
 * 会话管理实现。
 *
 * @author crx
 * @since 2026-10-08
 */
@Slf4j
@Service
public class ConversationServiceImpl extends ServiceImpl<ConversationMapper, Conversation>
        implements ConversationService {

    private static final long MAX_PAGE_SIZE = 100;

    /** 会话默认启用状态（conversation.status 是 tinyint，1 = 正常） */
    private static final int STATUS_ACTIVE = 1;

    /** 允许前端排序的字段（白名单）—— MyBatis-Plus 的排序是拼 SQL 的，
     *  不在白名单里的字段一律 40001，绝不把它拼进 SQL。 */
    private static final Map<String, SFunction<Conversation, ?>> SORTABLE = Map.of(
            "title", Conversation::getTitle,
            "createdAt", Conversation::getCreatedAt,
            "updatedAt", Conversation::getUpdatedAt);

    private final ChatMessageMapper messageMapper;
    private final ChatMessageToolTraceMapper toolTraceMapper;
    private final ChatSourceMapper sourceMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final AuditService auditService;
    private final RecycleBinService recycleBinService;
    private final ObjectMapper objectMapper;

    public ConversationServiceImpl(ChatMessageMapper messageMapper,
                                   ChatMessageToolTraceMapper toolTraceMapper,
                                   ChatSourceMapper sourceMapper,
                                   KnowledgeBaseService knowledgeBaseService,
                                   AuditService auditService,
                                   RecycleBinService recycleBinService,
                                   ObjectMapper objectMapper) {
        this.messageMapper = messageMapper;
        this.toolTraceMapper = toolTraceMapper;
        this.sourceMapper = sourceMapper;
        this.knowledgeBaseService = knowledgeBaseService;
        this.auditService = auditService;
        this.recycleBinService = recycleBinService;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConversationVO create(CreateConversationDTO dto) {
        // 若指定了知识库，必须存在且属于当前用户；若未指定则作为通用 AI 会话
        Long kbId = null;
        if (StringUtils.hasText(dto.getKnowledgeBaseId())
                && !"0".equals(dto.getKnowledgeBaseId().trim())
                && !"null".equalsIgnoreCase(dto.getKnowledgeBaseId().trim())) {
            try {
                kbId = Long.valueOf(dto.getKnowledgeBaseId().trim());
                if (kbId <= 0) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "知识库 id 格式不正确");
                }
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "知识库 id 格式不正确");
            }
            knowledgeBaseService.getAccessible(kbId);
        }

        Conversation conversation = new Conversation()
                .setUserId(SecurityUtils.getUserId())
                .setKnowledgeBaseId(kbId)
                .setTitle(dto.getTitle().trim())
                .setStatus(STATUS_ACTIVE)
                .setCreatedAt(LocalDateTime.now())
                .setUpdatedAt(LocalDateTime.now());
        save(conversation);

        auditService.recordSuccess(AuditConstants.ACTION_CONVERSATION_CREATE,
                AuditConstants.RESOURCE_CONVERSATION, String.valueOf(conversation.getId()),
                Map.of("title", conversation.getTitle(),
                       "knowledgeBaseId", kbId == null ? "NONE" : String.valueOf(kbId)));

        return ConversationVO.of(conversation, 0L);
    }

    @Override
    public PageResultVO<ConversationVO> page(long page, long pageSize,
                                             String sortBy, String sortOrder) {
        long safePage = Math.max(1, page);
        long safeSize = Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);

        LambdaQueryWrapper<Conversation> wrapper = new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, SecurityUtils.getUserId());
        // 兜底按 updatedAt 倒序 —— 最近聊过的排最前
        SortSupport.applyTo(wrapper, sortBy, sortOrder, SORTABLE,
                Conversation::getUpdatedAt, false);

        IPage<Conversation> result = page(new Page<>(safePage, safeSize), wrapper);

        List<Conversation> records = result.getRecords();
        if (records.isEmpty()) {
            return PageResultVO.of(result, List.of());
        }

        // 一次性把这一页所有会话的消息数查出来，避免逐行 count 造成 N+1
        List<Long> ids = records.stream().map(Conversation::getId).toList();
        Map<Long, Long> countMap = messageMapper.selectList(
                        Wrappers.<ChatMessage>lambdaQuery().in(ChatMessage::getConversationId, ids))
                .stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        ChatMessage::getConversationId, java.util.stream.Collectors.counting()));

        return PageResultVO.of(result, records.stream()
                .map(c -> ConversationVO.of(c, countMap.getOrDefault(c.getId(), 0L)))
                .toList());
    }

    @Override
    public ConversationDetailVO detail(Long conversationId) {
        Conversation conversation = requireOwned(conversationId);

        List<ChatMessage> messages = messageMapper.selectList(
                Wrappers.<ChatMessage>lambdaQuery()
                        .eq(ChatMessage::getConversationId, conversationId)
                        .orderByAsc(ChatMessage::getId));

        ConversationDetailVO vo = new ConversationDetailVO();
        ConversationVO base = ConversationVO.of(conversation, (long) messages.size());
        vo.setConversationId(base.getConversationId());
        vo.setKnowledgeBaseId(base.getKnowledgeBaseId());
        vo.setTitle(base.getTitle());
        vo.setModelName(base.getModelName());
        vo.setMessageCount(base.getMessageCount());
        vo.setCreatedAt(base.getCreatedAt());
        vo.setUpdatedAt(base.getUpdatedAt());
        vo.setMessages(messages.stream().map(this::toMessageVO).toList());

        // 助手消息带上引用来源 —— 前端要能点开看原文
        fillSources(vo.getMessages());
        // 助手消息带上垂直分表的工具轨迹
        fillToolTraces(vo.getMessages());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long conversationId) {
        Conversation conversation = requireOwned(conversationId);

        // ★ 必须在物理删之前登记回收站：put 会让 ConversationRecycleHandler 采集
        //   chat_message / chat_source 的快照。删完再调只能采到空集合。
        recycleBinService.put(RecycleResourceType.CONVERSATION, conversationId,
                conversation.getUserId(), conversation.getTitle());

        // ⚠️ 没有外键级联，必须手动清三张表。
        //    conversation 有 deleted 列 → 逻辑删除；
        //    chat_message / chat_source 没有 → 物理删除（跟会话一起消失，不留历史）。
        //    顺序：先删引用（依赖消息），再删消息，最后删会话。
        List<Long> messageIds = messageMapper.selectList(
                        Wrappers.<ChatMessage>lambdaQuery()
                                .select(ChatMessage::getId)
                                .eq(ChatMessage::getConversationId, conversationId))
                .stream().map(ChatMessage::getId).toList();

        int sources = 0;
        if (!messageIds.isEmpty()) {
            sources = sourceMapper.delete(Wrappers.<ChatSource>lambdaQuery()
                    .in(ChatSource::getMessageId, messageIds));
            toolTraceMapper.delete(Wrappers.<ChatMessageToolTrace>lambdaQuery()
                    .in(ChatMessageToolTrace::getMessageId, messageIds));
        }
        int messages = messageMapper.delete(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getConversationId, conversationId));
        removeById(conversationId);

        log.info("删除会话 id={} title={}，级联清理消息 {} 条、引用 {} 条",
                conversationId, conversation.getTitle(), messages, sources);

        auditService.recordSuccess(AuditConstants.ACTION_CONVERSATION_DELETE,
                AuditConstants.RESOURCE_CONVERSATION, String.valueOf(conversationId),
                Map.of("title", conversation.getTitle(),
                       "messagesRemoved", messages,
                       "sourcesRemoved", sources));
    }

    @Override
    public Conversation requireOwned(Long conversationId) {
        Conversation conversation = getById(conversationId);
        if (conversation == null) {
            throw new BizException(ErrorCode.CONVERSATION_NOT_FOUND);
        }
        // 不属于当前用户时也报「不存在」，不报 403 ——
        // 报 403 等于告诉调用方「这个 id 存在，只是不归你」
        if (!Objects.equals(conversation.getUserId(), SecurityUtils.getUserId())) {
            log.warn("用户 {} 试图访问不属于自己的会话 {}（属于用户 {}）",
                    SecurityUtils.getUserId(), conversationId, conversation.getUserId());
            throw new BizException(ErrorCode.CONVERSATION_NOT_FOUND);
        }
        return conversation;
    }

    // ---------- 内部 ----------

    private MessageVO toMessageVO(ChatMessage message) {
        MessageVO vo = MessageVO.of(message);
        if (StringUtils.hasText(message.getToolTraceJson())) {
            try {
                List<ChatToolTraceVO> trace = objectMapper.readValue(
                        message.getToolTraceJson(), new TypeReference<>() {
                        });
                if (trace != null && !trace.isEmpty()) {
                    vo.setToolTrace(trace);
                }
            } catch (Exception e) {
                log.warn("解析历史消息 tool_trace_json 失败 messageId={}：{}", message.getId(), e.getMessage());
            }
        }
        return vo;
    }

    /**
     * 给助手消息补上引用来源。
     * <p>
     * 一次查完所有引用再分组，不逐条查 —— 一个会话几十条消息，逐条查就是几十次 SQL。
     */
    private void fillSources(List<MessageVO> messages) {
        List<Long> assistantIds = messages.stream()
                .filter(m -> ChatConstants.ROLE_ASSISTANT.equals(m.getRole()))
                .map(m -> Long.valueOf(m.getMessageId()))
                .toList();

        if (assistantIds.isEmpty()) {
            return;
        }

        Map<Long, List<ChatSource>> grouped = sourceMapper.selectList(
                        Wrappers.<ChatSource>lambdaQuery().in(ChatSource::getMessageId, assistantIds))
                .stream()
                .collect(java.util.stream.Collectors.groupingBy(ChatSource::getMessageId));

        for (MessageVO message : messages) {
            List<ChatSource> sources = grouped.get(Long.valueOf(message.getMessageId()));
            if (sources != null && !sources.isEmpty()) {
                message.setSources(sources.stream()
                        .map(s -> SourceVO.of(s, s.getSourceTitle()))
                        .toList());
            }
        }
    }

    /**
     * 批量查询并组装助手消息的工具调用轨迹（优先读取独立的垂直分表）。
     */
    private void fillToolTraces(List<MessageVO> messages) {
        List<Long> assistantIds = messages.stream()
                .filter(m -> ChatConstants.ROLE_ASSISTANT.equals(m.getRole()))
                .map(m -> Long.valueOf(m.getMessageId()))
                .toList();

        if (assistantIds.isEmpty()) {
            return;
        }

        Map<Long, List<ChatMessageToolTrace>> grouped = toolTraceMapper.selectList(
                        Wrappers.<ChatMessageToolTrace>lambdaQuery()
                                .in(ChatMessageToolTrace::getMessageId, assistantIds)
                                .orderByAsc(ChatMessageToolTrace::getMessageId)
                                .orderByAsc(ChatMessageToolTrace::getStepOrder))
                .stream()
                .collect(java.util.stream.Collectors.groupingBy(ChatMessageToolTrace::getMessageId));

        for (MessageVO message : messages) {
            List<ChatMessageToolTrace> traces = grouped.get(Long.valueOf(message.getMessageId()));
            if (traces != null && !traces.isEmpty()) {
                List<ChatToolTraceVO> existing = message.getToolTrace();
                List<ChatToolTraceVO> list = new java.util.ArrayList<>(traces.size());
                for (int i = 0; i < traces.size(); i++) {
                    ChatMessageToolTrace trace = traces.get(i);
                    ChatToolTraceVO vo = ChatToolTraceVO.fromEntity(trace);
                    if (existing != null && i < existing.size() && StringUtils.hasText(existing.get(i).getCallId())) {
                        vo.setCallId(existing.get(i).getCallId());
                    }
                    list.add(vo);
                }
                message.setToolTrace(list);
            }
        }
    }
}
