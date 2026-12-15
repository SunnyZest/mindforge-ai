package com.zest.mindforgeai.client.ai.interview.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 三个分数均为 0~100。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InterviewAnalyzeResponse(Double score,
                                       InterviewTechnical technical,
                                       InterviewCommunication communication,
                                       List<String> missingPoints,
                                       String comment,
                                       String followUp) {
}