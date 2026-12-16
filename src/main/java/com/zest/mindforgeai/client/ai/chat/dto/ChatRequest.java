package com.zest.mindforgeai.client.ai.chat.dto;

import java.util.List;

public record ChatRequest(String userId,
                          String knowledgeBaseId,
                          String conversationId,
                          String query,
                          Integer topK,
                          Boolean enableRerank,
                          /** 可空 = 管理员配置的默认风格。 */
                          String promptId,
                          List<HistoryItem> history,
                          Boolean enableAgent,
                          Boolean enableThinking) {
    public ChatRequest(String userId,
                       String knowledgeBaseId,
                       String conversationId,
                       String query,
                       Integer topK,
                       Boolean enableRerank,
                       String promptId,
                       List<HistoryItem> history) {
        this(userId, knowledgeBaseId, conversationId, query, topK, enableRerank,
                promptId, history, false, false);
    }
}