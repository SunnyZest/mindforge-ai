package com.zest.mindforgeai.client.ai.agent.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentRuntimeStatusResponse(Integer toolCount,
                                        Integer skillCount,
                                        String source,
                                        String refreshedAt,
                                        String lastError) {
}