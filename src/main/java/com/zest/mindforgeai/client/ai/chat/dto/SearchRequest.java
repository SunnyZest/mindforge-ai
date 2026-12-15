package com.zest.mindforgeai.client.ai.chat.dto;

public record SearchRequest(String userId,
                            String knowledgeBaseId,
                            String query,
                            Integer topK,
                            Boolean enableRerank) {
}