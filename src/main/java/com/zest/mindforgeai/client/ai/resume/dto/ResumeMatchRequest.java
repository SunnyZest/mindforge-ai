package com.zest.mindforgeai.client.ai.resume.dto;

/** 传简历 + JD 两段文本，Python 不连数据库。 */
public record ResumeMatchRequest(String userId,
                                 String resumeId,
                                 String jobId,
                                 String resumeText,
                                 String jobText) {
}