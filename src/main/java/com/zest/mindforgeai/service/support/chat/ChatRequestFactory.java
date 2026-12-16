package com.zest.mindforgeai.service.support.chat;

import com.zest.mindforgeai.client.ai.chat.dto.ChatRequest;
import com.zest.mindforgeai.client.ai.chat.dto.HistoryItem;
import com.zest.mindforgeai.pojo.dto.SendMessageDTO;
import com.zest.mindforgeai.pojo.entity.Conversation;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import org.springframework.stereotype.Component;

import java.util.List;

/** 同步与流式对话共用同一份请求构造，避免字段或知识库范围逻辑漂移。 */
@Component
public class ChatRequestFactory {

    private final KnowledgeBaseService knowledgeBaseService;

    public ChatRequestFactory(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    public ChatRequest build(Conversation conversation, SendMessageDTO dto,
                             Long userId, List<HistoryItem> history) {
        boolean enableAgent = Boolean.TRUE.equals(dto.getEnableAgent());
        String effectiveKbIds = conversation.getKnowledgeBaseId() != null
                ? knowledgeBaseService.resolveDualTrackKbIds(conversation.getKnowledgeBaseId())
                : (enableAgent ? knowledgeBaseService.resolveSearchScopeKbIds(null) : null);

        return new ChatRequest(
                String.valueOf(userId),
                effectiveKbIds,
                String.valueOf(conversation.getId()),
                dto.getMessage(),
                dto.getTopK(),
                Boolean.TRUE.equals(dto.getEnableRerank()),
                dto.getPromptId(),
                history,
                enableAgent,
                Boolean.TRUE.equals(dto.getEnableThinking()));
    }
}