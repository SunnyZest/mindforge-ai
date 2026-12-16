package com.zest.mindforgeai.common.web;

import com.zest.mindforgeai.common.metrics.PerfMetricsRecorder;
import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 关键用户端接口的整体耗时。
 * <p>
 * 只在 {@code mindforge.perf-metrics.http-patterns} 配置的路径上生效；
 * 起始时间放在 request attribute 里，异步二次分派不会覆盖。
 */
@Component
public class PerfHttpInterceptor implements HandlerInterceptor {

    private static final String START_ATTR = PerfHttpInterceptor.class.getName() + ".start";

    private final PerfMetricsRecorder recorder;
    private final PerfMetricsProperties properties;

    public PerfHttpInterceptor(PerfMetricsRecorder recorder, PerfMetricsProperties properties) {
        this.recorder = recorder;
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (properties.isEnabled() && request.getAttribute(START_ATTR) == null) {
            request.setAttribute(START_ATTR, System.nanoTime());
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        if (!properties.isEnabled() || !(request.getAttribute(START_ATTR) instanceof Long start)) {
            return;
        }
        String pattern = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        boolean success = ex == null && response.getStatus() < 400;
        // 客户端主动断开不算服务端失败
        if (ex instanceof AsyncRequestNotUsableException) {
            success = response.getStatus() < 400;
        }
        recorder.recordHttp(request.getMethod(), pattern,
                (System.nanoTime() - start) / 1_000_000, success);
    }
}