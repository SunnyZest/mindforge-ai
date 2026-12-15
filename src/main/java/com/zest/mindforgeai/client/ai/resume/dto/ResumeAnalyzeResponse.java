package com.zest.mindforgeai.client.ai.resume.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ResumeAnalyzeResponse(Double overallScore,
                                    String summary,
                                    List<String> highlights,
                                    List<ResumeAnalyzeItem> items,
                                    Boolean truncated) {
}