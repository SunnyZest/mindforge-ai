package com.zest.mindforgeai.client.ai.agent.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

@JsonIgnoreProperties(ignoreUnknown = true)
public record McpDiscoveredTool(String name, String description, JsonNode inputSchema) {
}