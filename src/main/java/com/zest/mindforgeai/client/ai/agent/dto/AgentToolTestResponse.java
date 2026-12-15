package com.zest.mindforgeai.client.ai.agent.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentToolTestResponse(Boolean success,
                                    Integer durationMs,
                                    String summary,
                                    String output) {
}