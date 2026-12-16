package com.zest.mindforgeai.service.support.chat;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zest.mindforgeai.client.ai.chat.dto.HistoryItem;
import com.zest.mindforgeai.common.constant.ChatConstants;
import com.zest.mindforgeai.mapper.ChatMessageMapper;
import com.zest.mindforgeai.mapper.ConversationMapper;
import com.zest.mindforgeai.pojo.entity.ChatMessage;
import com.zest.mindforgeai.pojo.entity.Conversation;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/** 对话消息的新增、历史读取与会话排序刷新。 */
@Component
public class ChatMessageStore {

    private final ChatMessageMapper messageMapper;
    private final ConversationMapper conversationMapper;

    public ChatMessageStore(ChatMessageMapper messageMapper,
                            ConversationMapper conversationMapper) {
        this.messageMapper = messageMapper;
        this.conversationMapper = conversationMapper;
    }

    public Long save(Long conversationId, Long userId, String role,
                     String content, String modelName) {
        ChatMessage message = new ChatMessage()
                .setConversationId(conversationId)
                .setUserId(userId)
                .setRole(role)
                .setContent(content == null ? "" : content)
                .setModelName(modelName)
                .setCreatedAt(LocalDateTime.now());
        messageMapper.insert(message);
        return message.getId();
    }

    /** 取最近几轮历史（时间正序）；先倒序取 N 条再翻回来，避免拿到最早的几条。 */
    public List<HistoryItem> loadHistory(Long conversationId) {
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

    /** 会话列表按 updated_at 排序，所以每次对话后要把它顶上去。 */
    public void touch(Long conversationId) {
        conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                .eq(Conversation::getId, conversationId)
                .set(Conversation::getUpdatedAt, LocalDateTime.now()));
    }
}