package com.zest.mindforgeai.client.ai.agent.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record McpDiscoverResponse(List<McpDiscoveredTool> tools, Integer total) {
}