package com.zest.mindforgeai.client.ai.transport;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Python 侧统一响应包装：{@code {code, message, data}}。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiEnvelope<T>(Integer code, String message, T data) {
}