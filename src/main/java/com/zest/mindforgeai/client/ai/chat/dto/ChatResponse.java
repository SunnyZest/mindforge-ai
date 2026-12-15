package com.zest.mindforgeai.client.ai.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatResponse(String answer,
                           List<RagSource> sources,
                           Boolean hasContext,
                           /** false = 模型判断资料不足，返回的是兜底话术。 */
                           Boolean hasAnswer,
                           Boolean contextTruncated,
                           List<ToolTraceItem> toolTrace) {
    public ChatResponse(String answer,
                        List<RagSource> sources,
                        Boolean hasContext,
                        Boolean hasAnswer,
                        Boolean contextTruncated) {
        this(answer, sources, hasContext, hasAnswer, contextTruncated, null);
    }
}