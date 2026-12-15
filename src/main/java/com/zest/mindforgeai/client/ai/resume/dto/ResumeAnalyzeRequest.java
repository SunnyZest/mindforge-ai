package com.zest.mindforgeai.client.ai.resume.dto;

public record ResumeAnalyzeRequest(String userId,
                                   String resumeId,
                                   String resumeText,
                                   String jobText,
                                   String target,
                                   String knowledgeBaseId) {
    public ResumeAnalyzeRequest(String userId,
                                String resumeId,
                                String resumeText,
                                String jobText,
                                String target) {
        this(userId, resumeId, resumeText, jobText, target, null);
    }
}