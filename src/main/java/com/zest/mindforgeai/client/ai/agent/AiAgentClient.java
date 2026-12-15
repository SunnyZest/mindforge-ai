package com.zest.mindforgeai.client.ai.agent;

import com.zest.mindforgeai.client.ai.agent.dto.AgentRuntimeStatusResponse;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestRequest;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestResponse;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverRequest;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/** Agent 工具发现、测试与配置热刷新。 */
@Slf4j
@Component
public class AiAgentClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiAgentClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public McpDiscoverResponse discoverMcpTools(McpDiscoverRequest request) {
        AiEnvelope<McpDiscoverResponse> envelope = callExecutor.post(
                restClients.main(), PATH_AGENT_MCP_DISCOVER, request,
                new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public AgentToolTestResponse testAgentTool(AgentToolTestRequest request) {
        AiEnvelope<AgentToolTestResponse> envelope = callExecutor.post(
                restClients.main(), PATH_AGENT_TOOL_TEST, request,
                new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public AgentRuntimeStatusResponse getRuntimeStatus() {
        AiEnvelope<AgentRuntimeStatusResponse> envelope = callExecutor.get(
                restClients.config(), PATH_AGENT_STATUS, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public AgentRuntimeStatusResponse refreshConfig() {
        AiEnvelope<AgentRuntimeStatusResponse> envelope = callExecutor.call(
                PATH_AGENT_CONFIG_REFRESH, () -> restClients.config().post()
                        .uri(PATH_AGENT_CONFIG_REFRESH)
                        .header(HEADER_TRACE_ID, callExecutor.currentTraceId())
                        .header(HEADER_USER_ID, callExecutor.currentUserId())
                        .retrieve()
                        .body(new ParameterizedTypeReference<>() {
                        }));
        return envelope.data();
    }

    /** 尽力而为；失败由 Python 的 60 秒轮询兜底。 */
    public void refreshConfigQuietly() {
        try {
            restClients.config().post()
                    .uri(PATH_AGENT_CONFIG_REFRESH)
                    .header(HEADER_TRACE_ID, callExecutor.currentTraceId())
                    .header(HEADER_USER_ID, callExecutor.currentUserId())
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            log.warn("通知 Python 立即刷新 Agent 配置失败（将由 60 秒轮询兜底）：{}", e.getMessage());
        }
    }
}