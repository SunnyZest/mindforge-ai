package com.zest.mindforgeai.client.ai.agent.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

public record AgentToolTestRequest(String code,
                                   String name,
                                   String description,
                                   String toolType,
                                   JsonNode parametersSchema,
                                   String httpUrl,
                                   String httpMethod,
                                   String mcpToolName,
                                   Map<String, String> authHeaders,
                                   Integer timeoutSeconds,
                                   Map<String, Object> arguments,
                                   String testUserId,
                                   String knowledgeBaseId) {
}