package com.zest.mindforgeai.client.ai.interview.dto;

import java.util.List;

public record InterviewAnalyzeRequest(String userId,
                                      String interviewId,
                                      String question,
                                      String answer,
                                      List<String> expectedPoints,
                                      String interviewType) {
}