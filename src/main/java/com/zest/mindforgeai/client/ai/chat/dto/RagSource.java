package com.zest.mindforgeai.client.ai.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RagSource(String chunkId,
                         String documentId,
                         String knowledgeBaseId,
                         Integer chunkIndex,
                         String content,
                         Double score) {
}