package com.zest.mindforgeai.client.ai.calendar.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record UrlExtractResponse(String url, String title, String content, Integer charCount) {
}