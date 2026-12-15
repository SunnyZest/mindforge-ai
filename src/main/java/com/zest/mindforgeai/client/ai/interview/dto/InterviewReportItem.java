package com.zest.mindforgeai.client.ai.interview.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** analysis 是 interview_question.ai_analysis 的原始 JSON。 */
public record InterviewReportItem(Integer questionNo,
                                  String question,
                                  String answer,
                                  Double score,
                                  JsonNode analysis) {
}