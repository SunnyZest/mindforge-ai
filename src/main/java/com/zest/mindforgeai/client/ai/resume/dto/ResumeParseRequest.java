package com.zest.mindforgeai.client.ai.resume.dto;

public record ResumeParseRequest(String userId,
                                 String resumeId,
                                 String fileUrl,
                                 String fileType,
                                 String targetPosition) {
}