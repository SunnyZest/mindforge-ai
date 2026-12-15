package com.zest.mindforgeai.client.ai.platform.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** source=java 来自管理端配置；source=env 回退环境变量。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EffectiveConfigScene(String scene,
                                   String model,
                                   String source,
                                   String baseUrl,
                                   Boolean hasKey) {
}