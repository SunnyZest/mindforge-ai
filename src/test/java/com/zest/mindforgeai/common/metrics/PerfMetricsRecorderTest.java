package com.zest.mindforgeai.common.metrics;

import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("耗时指标内存采集")
class PerfMetricsRecorderTest {

    private final PerfMetricsRecorder recorder =
            new PerfMetricsRecorder(new PerfMetricsProperties());

    @Test
    @DisplayName("只摘走已结束的分钟，当前分钟保留")
    void drainOnlyClosedMinutes() {
        recorder.recordAt(1_000, PerfMetricType.AI_CALL, "RAG_CHAT", 120, true);

        Map<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> drained =
                recorder.drainClosedMinutes(1_000);

        assertThat(drained).isEmpty();
        assertThat(recorder.pendingKeyCount()).isEqualTo(1);

        Map<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> nextMinute =
                recorder.drainClosedMinutes(1_001);
        assertThat(nextMinute).hasSize(1);
        assertThat(recorder.pendingKeyCount()).isZero();

        PerfMetricsRecorder.PerfSnapshot snapshot = nextMinute.values().iterator().next();
        assertThat(snapshot.sampleCount()).isEqualTo(1);
        assertThat(snapshot.successCount()).isEqualTo(1);
        assertThat(snapshot.maxMs()).isEqualTo(120);
    }

    @Test
    @DisplayName("成功与失败进入不同的桶区间")
    void successAndFailureUseDifferentOffsets() {
        recorder.recordAt(2_000, PerfMetricType.ASYNC_TASK, "INTERVIEW_REPORT", 900, true);
        recorder.recordAt(2_000, PerfMetricType.ASYNC_TASK, "INTERVIEW_REPORT", 30_000, false);

        PerfMetricsRecorder.PerfSnapshot snapshot = drainOne();

        assertThat(snapshot.successCount()).isEqualTo(1);
        assertThat(snapshot.failureCount()).isEqualTo(1);
        assertThat(snapshot.histogram()[PerfHistogram.bucketIndex(900)]).isEqualTo(1);
        assertThat(snapshot.histogram()[PerfHistogram.BUCKET_COUNT
                + PerfHistogram.bucketIndex(30_000)]).isEqualTo(1);
    }

    @Test
    @DisplayName("restore 把失败的快照合并回内存")
    void restoreMergesSnapshotBack() {
        recorder.recordAt(3_000, PerfMetricType.HTTP_API, "GET /app/chat", 100, true);
        Map<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> drained =
                recorder.drainClosedMinutes(3_001);

        recorder.restore(drained);
        PerfMetricsRecorder.PerfSnapshot merged = drainOne();

        assertThat(merged.sampleCount()).isEqualTo(1);
        assertThat(merged.successCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("关闭开关后不采集")
    void disabledRecorderIgnoresRecords() {
        PerfMetricsProperties disabled = new PerfMetricsProperties();
        disabled.setEnabled(false);
        PerfMetricsRecorder off = new PerfMetricsRecorder(disabled);

        off.record(PerfMetricType.AI_CALL, "RAG_CHAT", 100, true);

        assertThat(off.drainClosedMinutes(Long.MAX_VALUE)).isEmpty();
    }

    private PerfMetricsRecorder.PerfSnapshot drainOne() {
        return recorder.drainClosedMinutes(Long.MAX_VALUE)
                .values().iterator().next();
    }
}