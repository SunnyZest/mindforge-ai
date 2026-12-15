package com.zest.mindforgeai.client.ai.platform.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 没配置的用途也会出现（source=env）。
 * refreshedAt 原样保留 ISO 带时区字符串，避免丢掉偏移。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EffectiveConfigResponse(List<EffectiveConfigScene> scenes,
                                      String refreshedAt,
                                      String lastError) {
}