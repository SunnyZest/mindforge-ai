package com.zest.mindforgeai.client.ai.interview.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 字段直接对齐 interview_report 表；engineering/jobFit 可只给其一。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InterviewReportResponse(Double overallScore,
                                      Double technicalScore,
                                      Double communicationScore,
                                      Double problemSolvingScore,
                                      Double engineeringScore,
                                      Double jobFitScore,
                                      List<String> strengths,
                                      List<String> weaknesses,
                                      List<String> suggestions,
                                      String reportText) {
}