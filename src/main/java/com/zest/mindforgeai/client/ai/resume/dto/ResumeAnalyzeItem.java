package com.zest.mindforgeai.client.ai.resume.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * needsFact=true 时 rewritten 必为 null，由 missingFact 说明要补什么；
 * false 时 rewritten 只是表达改写，事实不变。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResumeAnalyzeItem(String target,
                                String original,
                                String issue,
                                String suggestion,
                                String rewritten,
                                Boolean needsFact,
                                String missingFact) {
}