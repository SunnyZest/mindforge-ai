package com.zest.mindforgeai.client.ai.agent.dto;

import java.util.Map;

public record McpDiscoverRequest(String serverUrl,
                                 Map<String, String> headers,
                                 Integer timeoutSeconds) {
}