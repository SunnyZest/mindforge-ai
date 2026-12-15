package com.zest.mindforgeai.client.ai.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SearchResponse(List<RagSource> results, Integer total, Boolean reranked) {
}