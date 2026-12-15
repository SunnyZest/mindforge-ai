package com.zest.mindforgeai.client.ai.resume.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ResumeParseSkill(String name, String type, String proficiency, Double years) {
}