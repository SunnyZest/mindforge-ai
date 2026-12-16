package com.zest.mindforgeai.client.ai.transport;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.context.TraceIdHolder;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.metrics.PerfMetricsRecorder;
import com.zest.mindforgeai.security.LoginUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.function.Supplier;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.HEADER_TRACE_ID;
import static com.zest.mindforgeai.client.ai.AiServiceConstants.HEADER_USER_ID;

/**
 * 统一发请求、校验响应信封、翻译 Python 错误码。
 * 领域 client 只关心路径和 DTO，不重复写 trace/user header 与异常分支。
 */
@Slf4j
@Component
public class AiCallExecutor {

    private final ObjectMapper objectMapper;
    private final PerfMetricsRecorder perfMetrics;

    public AiCallExecutor(ObjectMapper objectMapper, PerfMetricsRecorder perfMetrics) {
        this.objectMapper = objectMapper;
        this.perfMetrics = perfMetrics;
    }

    public <T> AiEnvelope<T> post(RestClient client, String path, Object body,
                                  ParameterizedTypeReference<AiEnvelope<T>> typeRef) {
        return call(path, () -> client.post()
                .uri(path)
                // traceId/userId 是请求级 ThreadLocal，不能放进 defaultHeader
                .header(HEADER_TRACE_ID, currentTraceId())
                .header(HEADER_USER_ID, currentUserId())
                .body(body)
                .retrieve()
                .body(typeRef));
    }

    public <T> AiEnvelope<T> get(RestClient client, String path,
                                 ParameterizedTypeReference<AiEnvelope<T>> typeRef) {
        return call(path, () -> client.get()
                .uri(path)
                .header(HEADER_TRACE_ID, currentTraceId())
                .header(HEADER_USER_ID, currentUserId())
                .retrieve()
                .body(typeRef));
    }

    public <T> AiEnvelope<T> call(String path, Supplier<AiEnvelope<T>> request) {
        long start = System.nanoTime();
        boolean success = false;
        try {
            AiEnvelope<T> envelope = request.get();
            if (envelope == null) {
                throw new BizException(ErrorCode.AI_SERVICE_ERROR, "AI 服务返回了空响应");
            }
            if (envelope.code() == null || envelope.code() != 0) {
                throw new BizException(ErrorCode.AI_SERVICE_ERROR,
                        "AI 服务返回错误：" + envelope.message());
            }
            if (envelope.data() == null) {
                throw new BizException(ErrorCode.AI_SERVICE_ERROR, "AI 服务返回的数据为空");
            }
            success = true;
            return envelope;

        } catch (BizException e) {
            throw e;

        } catch (ResourceAccessException e) {
            log.error("调用 AI 服务失败 path={}", path, e);
            throw new BizException(ErrorCode.AI_SERVICE_TIMEOUT,
                    "AI 服务暂时不可用，请稍后重试");

        } catch (RestClientResponseException e) {
            String errorBody = e.getResponseBodyAsString();
            log.error("AI 服务返回异常状态 path={} status={} body={}",
                    path, e.getStatusCode(), errorBody);
            throw translateErrorStatus(e.getStatusCode(), errorBody);

        } catch (RestClientException e) {
            // 2xx 但响应体读不出来，最常见是本端读超时先于服务端触发
            log.error("AI 服务响应读取失败（多半是本端读超时先于服务端触发）path={}", path, e);
            throw new BizException(ErrorCode.AI_SERVICE_TIMEOUT,
                    "AI 服务响应超时或连接中断，请稍后重试");

        } catch (Exception e) {
            log.error("调用 AI 服务出现未知错误 path={}", path, e);
            throw new BizException(ErrorCode.AI_SERVICE_ERROR, "调用 AI 服务失败");

        } finally {
            perfMetrics.recordAiCall(path,
                    (System.nanoTime() - start) / 1_000_000, success);
        }
    }

    /** Python 错误码与本项目 ErrorCode 同值，优先翻回枚举，避免退化成笼统的 50201。 */
    public BizException translateErrorStatus(HttpStatusCode status, String body) {
        AiEnvelope<Object> envelope = parseEnvelope(body);
        if (envelope != null && envelope.code() != null && envelope.code() != 0) {
            return new BizException(
                    ErrorCode.fromCode(envelope.code()).orElse(ErrorCode.AI_SERVICE_ERROR),
                    envelope.message());
        }
        log.warn("AI 服务返回非约定信封：status={} body={}", status, body);
        return new BizException(ErrorCode.AI_SERVICE_ERROR);
    }

    public String currentTraceId() {
        String traceId = TraceIdHolder.get();
        return traceId == null ? "" : traceId;
    }

    public String currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !(authentication.getPrincipal() instanceof LoginUser loginUser)
                || loginUser.getUserId() == null) {
            return "";
        }
        return String.valueOf(loginUser.getUserId());
    }

    private AiEnvelope<Object> parseEnvelope(String body) {
        if (!StringUtils.hasText(body)) {
            return null;
        }
        try {
            return objectMapper.readValue(body, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.debug("AI 服务的异常响应不是约定的 JSON 信封，忽略：{}", e.getMessage());
            return null;
        }
    }
}