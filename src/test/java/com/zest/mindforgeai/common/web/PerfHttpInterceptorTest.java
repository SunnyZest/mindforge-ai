package com.zest.mindforgeai.common.web;

import com.zest.mindforgeai.common.metrics.PerfMetricKey;
import com.zest.mindforgeai.common.metrics.PerfMetricType;
import com.zest.mindforgeai.common.metrics.PerfMetricsRecorder;
import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("关键接口耗时拦截器")
class PerfHttpInterceptorTest {

    private final PerfMetricsRecorder recorder =
            new PerfMetricsRecorder(new PerfMetricsProperties());
    private final PerfHttpInterceptor interceptor =
            new PerfHttpInterceptor(recorder, new PerfMetricsProperties());

    @Test
    @DisplayName("2xx 记为成功，名称用接口模板")
    void recordsSuccessWithPattern() {
        Map.Entry<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> entry =
                run("/app/conversations/{id}/messages/stream", 200, null);

        assertThat(entry.getKey().type()).isEqualTo(PerfMetricType.HTTP_API);
        assertThat(entry.getKey().name())
                .isEqualTo("POST /app/conversations/{id}/messages/stream");
        assertThat(entry.getValue().successCount()).isEqualTo(1);
        assertThat(entry.getValue().failureCount()).isZero();
    }

    @Test
    @DisplayName("5xx 记为失败")
    void recordsFailureOnServerError() {
        Map.Entry<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> entry =
                run("/app/chat", 500, null);

        assertThat(entry.getValue().failureCount()).isEqualTo(1);
        assertThat(entry.getValue().successCount()).isZero();
    }

    private Map.Entry<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> run(
            String pattern, int status, Exception ex) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", pattern);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(status);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), ex);

        Map<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> drained =
                recorder.drainClosedMinutes(Long.MAX_VALUE);
        assertThat(drained).hasSize(1);
        return drained.entrySet().iterator().next();
    }
}