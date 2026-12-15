package com.zest.mindforgeai.client.ai.interview.dto;

public record InterviewGenerateRequest(String userId,
                                       String interviewId,
                                       String interviewType,
                                       String difficulty,
                                       Integer questionCount,
                                       String resumeText,
                                       String jobText,
                                       String knowledgeBaseId) {
    public InterviewGenerateRequest(String userId,
                                    String interviewId,
                                    String interviewType,
                                    String difficulty,
                                    Integer questionCount,
                                    String resumeText,
                                    String jobText) {
        this(userId, interviewId, interviewType, difficulty, questionCount, resumeText, jobText, null);
    }
}