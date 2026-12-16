package com.zest.mindforgeai.client.ai.chat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.ai.chat.dto.ChatRequest;
import com.zest.mindforgeai.client.ai.chat.dto.ChatResponse;
import com.zest.mindforgeai.client.ai.chat.dto.RagSource;
import com.zest.mindforgeai.client.ai.chat.dto.SearchRequest;
import com.zest.mindforgeai.client.ai.chat.dto.SearchResponse;
import com.zest.mindforgeai.client.ai.chat.dto.ToolTraceItem;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.metrics.PerfMetricsRecorder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/** Chat / RAG 域 client：普通问答、纯检索、流式问答。 */
@Slf4j
@Component
public class AiChatClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;
    private final ObjectMapper objectMapper;
    private final PerfMetricsRecorder perfMetrics;

    public AiChatClient(AiRestClients restClients,
                        AiCallExecutor callExecutor,
                        ObjectMapper objectMapper,
                        PerfMetricsRecorder perfMetrics) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
        this.objectMapper = objectMapper;
        this.perfMetrics = perfMetrics;
    }

    public ChatResponse chat(ChatRequest request) {
        AiEnvelope<ChatResponse> envelope = callExecutor.post(
                restClients.main(), PATH_CHAT, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public SearchResponse search(SearchRequest request) {
        AiEnvelope<SearchResponse> envelope = callExecutor.post(
                restClients.main(), PATH_SEARCH, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    /**
     * 同步阻塞读完整条 SSE 流；worker 回调在读取线程上执行，不要做重活。
     */
    public void chatStream(ChatRequest request, ChatStreamHandler handler) {
        long start = System.nanoTime();
        boolean success = false;
        boolean[] firstDeltaSeen = {false};
        ChatStreamHandler timedHandler = new ChatStreamHandler() {
            @Override
            public void onSources(List<RagSource> sources, boolean hasContext, boolean contextTruncated) {
                handler.onSources(sources, hasContext, contextTruncated);
            }

            @Override
            public void onToolCall(String callId, String toolName, String displayName,
                                   String toolType, Map<String, Object> arguments, Integer step) {
                handler.onToolCall(callId, toolName, displayName, toolType, arguments, step);
            }

            @Override
            public void onToolResult(String callId, String toolName, String displayName,
                                     boolean success, int durationMs, String summary, Integer step) {
                handler.onToolResult(callId, toolName, displayName, success, durationMs, summary, step);
            }

            @Override
            public void onDelta(String text) {
                if (!firstDeltaSeen[0]) {
                    firstDeltaSeen[0] = true;
                    perfMetrics.recordAiTtft(PATH_CHAT_STREAM,
                            (System.nanoTime() - start) / 1_000_000);
                }
                handler.onDelta(text);
            }

            @Override
            public void onDone(String answer, boolean hasAnswer) {
                handler.onDone(answer, hasAnswer);
            }

            @Override
            public void onDone(String answer, boolean hasAnswer, List<ToolTraceItem> toolTrace) {
                handler.onDone(answer, hasAnswer, toolTrace);
            }

            @Override
            public void onError(int code, String message) {
                handler.onError(code, message);
            }
        };
        try {
            Boolean streamOk = restClients.main().post()
                    .uri(PATH_CHAT_STREAM)
                    .header(HEADER_TRACE_ID, callExecutor.currentTraceId())
                    .header(HEADER_USER_ID, callExecutor.currentUserId())
                    .body(request)
                    .exchange((req, res) -> readSseStream(res, timedHandler));
            success = Boolean.TRUE.equals(streamOk);

        } catch (BizException e) {
            throw e;

        } catch (ResourceAccessException e) {
            log.error("流式对话连接失败 path={}", PATH_CHAT_STREAM, e);
            throw new BizException(ErrorCode.AI_SERVICE_TIMEOUT, "AI 服务暂时不可用，请稍后重试");

        } catch (RestClientException e) {
            log.error("流式对话中断 path={}", PATH_CHAT_STREAM, e);
            throw new BizException(ErrorCode.AI_SERVICE_ERROR, "AI 回答中断，已输出的内容可能不完整");

        } catch (Exception e) {
            log.error("流式对话出现未知错误 path={}", PATH_CHAT_STREAM, e);
            throw new BizException(ErrorCode.AI_SERVICE_ERROR, "调用 AI 服务失败");

        } finally {
            perfMetrics.recordAiCall(PATH_CHAT_STREAM,
                    (System.nanoTime() - start) / 1_000_000, success);
        }
    }

    /** @return true 表示流正常读完；收到 error 事件返回 false */
    private boolean readSseStream(ClientHttpResponse res, ChatStreamHandler handler) throws IOException {
        HttpStatusCode status = res.getStatusCode();
        if (!status.is2xxSuccessful()) {
            String body = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
            log.error("AI 服务返回异常状态 path={} status={} body={}",
                    PATH_CHAT_STREAM, status, body);
            throw callExecutor.translateErrorStatus(status, body);
        }

        boolean success = true;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(res.getBody(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(SSE_DATA_PREFIX)) {
                    continue;
                }
                String payload = line.substring(SSE_DATA_PREFIX.length()).trim();
                if (!payload.isEmpty() && !dispatchSseEvent(payload, handler)) {
                    success = false;
                }
            }
        }
        return success;
    }

    /** @return false 表示这是一条 error 事件 */
    private boolean dispatchSseEvent(String payload, ChatStreamHandler handler) {
        JsonNode node;
        try {
            node = objectMapper.readTree(payload);
        } catch (Exception e) {
            log.warn("流式对话的事件不是合法 JSON，已跳过：{}", payload);
            return true;
        }

        if (!node.has("type") && node.has("content")) {
            handler.onDelta(node.path("content").asText(""));
            return true;
        }

        String type = node.path("type").asText("");
        switch (type) {
            case "sources" -> handler.onSources(
                    objectMapper.convertValue(node.path("sources"),
                            new TypeReference<List<RagSource>>() {
                            }),
                    node.path("hasContext").asBoolean(false),
                    node.path("contextTruncated").asBoolean(false));
            case "tool_call" -> handler.onToolCall(
                    node.path("callId").asText(""),
                    node.path("toolName").asText(""),
                    node.path("displayName").asText(""),
                    node.path("toolType").asText(""),
                    node.has("arguments") && node.get("arguments").isObject()
                            ? objectMapper.convertValue(node.get("arguments"),
                            new TypeReference<Map<String, Object>>() {
                            })
                            : Map.of(),
                    node.path("step").asInt(1));
            case "tool_result" -> handler.onToolResult(
                    node.path("callId").asText(""),
                    node.path("toolName").asText(""),
                    node.path("displayName").asText(""),
                    node.path("success").asBoolean(false),
                    node.path("durationMs").asInt(0),
                    node.path("summary").asText(""),
                    node.path("step").asInt(1));
            case "delta" -> handler.onDelta(
                    node.has("text") ? node.path("text").asText("") : node.path("content").asText(""));
            case "message" -> handler.onDelta(
                    node.has("content") ? node.path("content").asText("") : node.path("text").asText(""));
            case "done" -> {
                List<ToolTraceItem> toolTrace = node.has("toolTrace") && node.get("toolTrace").isArray()
                        ? objectMapper.convertValue(node.get("toolTrace"),
                        new TypeReference<List<ToolTraceItem>>() {
                        })
                        : List.of();
                handler.onDone(
                        node.path("answer").asText(null),
                        node.path("hasAnswer").asBoolean(false),
                        toolTrace);
            }
            case "error" -> {
                handler.onError(
                        node.path("code").asInt(ErrorCode.AI_SERVICE_ERROR.getCode()),
                        node.path("message").asText("AI 服务出错"));
                return false;
            }
            default -> log.debug("流式对话出现未知事件类型，已跳过：{}", type);
        }
        return true;
    }
}