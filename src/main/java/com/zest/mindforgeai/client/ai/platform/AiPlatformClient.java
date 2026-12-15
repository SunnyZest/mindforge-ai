package com.zest.mindforgeai.client.ai.platform;

import com.zest.mindforgeai.client.ai.platform.dto.AiStatus;
import com.zest.mindforgeai.client.ai.platform.dto.EffectiveConfigResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/** AI 服务状态与当前生效配置。 */
@Component
public class AiPlatformClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiPlatformClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public AiStatus status() {
        AiEnvelope<AiStatus> envelope = callExecutor.get(
                restClients.probe(), PATH_STATUS, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public EffectiveConfigResponse effectiveConfig() {
        AiEnvelope<EffectiveConfigResponse> envelope = callExecutor.get(
                restClients.config(), PATH_CONFIG_EFFECTIVE, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }
}