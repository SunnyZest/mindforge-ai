package com.zest.mindforgeai.client.ai.job.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JobParseResponse(String summary,
                               JsonNode structured,
                               List<JobParseSkill> skills,
                               Boolean truncated) {
}