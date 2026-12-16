package com.zest.mindforgeai.common.metrics;

import com.zest.mindforgeai.support.AbstractApiTest;
import com.zest.mindforgeai.task.PerfMetricsTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 内存分钟桶 → perf_metric_bucket 的落库与合并。 */
@DisplayName("性能指标落库")
class PerfMetricsFlushTest extends AbstractApiTest {

    @Autowired
    private PerfMetricsRecorder recorder;

    @Autowired
    private PerfMetricsTask metricsTask;

    @Test
    @DisplayName("已结束的分钟落库，同一分钟再次落库时合并")
    void flushWritesAndMerges() {
        long pastMinute = PerfMetricsRecorder.currentEpochMinute() - 5;
        recorder.recordAt(pastMinute, PerfMetricType.AI_CALL, "RAG_CHAT", 900, true);
        recorder.recordAt(pastMinute, PerfMetricType.AI_CALL, "RAG_CHAT", 1_500, false);

        metricsTask.flush();

        Map<String, Object> first = queryRow();
        assertThat(((Number) first.get("sample_count")).longValue()).isEqualTo(2);
        assertThat(((Number) first.get("success_count")).longValue()).isEqualTo(1);
        assertThat(((Number) first.get("failure_count")).longValue()).isEqualTo(1);
        assertThat(((Number) first.get("duration_sum_ms")).longValue()).isEqualTo(2_400);
        long[] histogram = PerfHistogram.parseJson((String) first.get("histogram"));
        assertThat(histogram[PerfHistogram.bucketIndex(900)]).isEqualTo(1);
        assertThat(histogram[PerfHistogram.BUCKET_COUNT
                + PerfHistogram.bucketIndex(1_500)]).isEqualTo(1);

        recorder.recordAt(pastMinute, PerfMetricType.AI_CALL, "RAG_CHAT", 300, true);
        metricsTask.flush();

        Map<String, Object> merged = queryRow();
        assertThat(((Number) merged.get("sample_count")).longValue()).isEqualTo(3);
        assertThat(((Number) merged.get("success_count")).longValue()).isEqualTo(2);
        assertThat(((Number) merged.get("failure_count")).longValue()).isEqualTo(1);
        assertThat(((Number) merged.get("duration_sum_ms")).longValue()).isEqualTo(2_700);
        assertThat(((Number) merged.get("max_ms")).intValue()).isEqualTo(1_500);
    }

    private Map<String, Object> queryRow() {
        return jdbc.queryForMap("""
                SELECT sample_count, success_count, failure_count,
                       duration_sum_ms, max_ms, histogram
                FROM perf_metric_bucket
                WHERE metric_type = 'AI_CALL' AND metric_name = 'RAG_CHAT'
                """);
    }
}