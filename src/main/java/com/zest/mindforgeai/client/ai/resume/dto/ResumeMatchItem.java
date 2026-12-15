package com.zest.mindforgeai.client.ai.resume.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** verdict=MATCHED 时 evidence 必非空；其余结论允许为空。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResumeMatchItem(String category,
                              String requirement,
                              String verdict,
                              String evidence,
                              String advice) {
}