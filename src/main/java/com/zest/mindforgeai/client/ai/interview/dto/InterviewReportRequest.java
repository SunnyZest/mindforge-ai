package com.zest.mindforgeai.client.ai.interview.dto;

import java.util.List;

public record InterviewReportRequest(String userId,
                                     String interviewId,
                                     String interviewType,
                                     String jobTitle,
                                     List<InterviewReportItem> items) {
}