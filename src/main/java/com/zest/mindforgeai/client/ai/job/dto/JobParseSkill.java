package com.zest.mindforgeai.client.ai.job.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JobParseSkill(String name, String type, String requiredLevel, Boolean required) {
}