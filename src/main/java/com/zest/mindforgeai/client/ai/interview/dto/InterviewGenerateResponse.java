package com.zest.mindforgeai.client.ai.interview.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record InterviewGenerateResponse(List<InterviewGeneratedQuestion> questions) {
}