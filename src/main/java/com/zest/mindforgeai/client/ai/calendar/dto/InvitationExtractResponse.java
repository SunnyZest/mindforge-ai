package com.zest.mindforgeai.client.ai.calendar.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** sourceText 是解析后的正文，仅用于 Java 证据校验，不返回前端。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InvitationExtractResponse(String sourceText,
                                        List<InvitationExtractedEvent> events,
                                        Boolean truncated) {
}