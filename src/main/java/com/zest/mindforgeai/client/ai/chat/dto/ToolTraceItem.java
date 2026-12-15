package com.zest.mindforgeai.client.ai.chat.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ToolTraceItem(String callId,
                            String toolName,
                            String displayName,
                            String toolType,
                            Map<String, Object> arguments,
                            Boolean success,
                            Integer durationMs,
                            String summary,
                            Integer step) {
}