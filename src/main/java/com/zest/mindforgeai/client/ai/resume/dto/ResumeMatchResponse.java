package com.zest.mindforgeai.client.ai.resume.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ResumeMatchResponse(Double overallScore,
                                  String summary,
                                  List<ResumeMatchItem> items,
                                  List<String> matchedSkills,
                                  List<String> missingSkills,
                                  List<String> matchedExperience,
                                  List<String> missingExperience,
                                  List<String> suggestions,
                                  Boolean truncated) {
}