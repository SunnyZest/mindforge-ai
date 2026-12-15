package com.zest.mindforgeai.client.ai.calendar.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Map;

/**
 * 所有字段都可为 null，null = 原文没写。
 * evidence 是「字段名 → 支撑该值的原文片段」，Java 侧会逐项做子串校验。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InvitationExtractedEvent(String title,
                                       String companyName,
                                       String positionName,
                                       String eventType,
                                       String eventAt,
                                       Boolean eventAtDerived,
                                       Integer durationMinutes,
                                       String eventMode,
                                       String location,
                                       String meetingUrl,
                                       String interviewer,
                                       String note,
                                       Map<String, String> evidence) {
}