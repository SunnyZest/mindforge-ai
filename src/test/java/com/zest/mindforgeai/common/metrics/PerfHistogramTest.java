package com.zest.mindforgeai.common.metrics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("耗时直方图与分位数")
class PerfHistogramTest {

    @Test
    @DisplayName("桶边界按上界闭合")
    void bucketIndexUsesUpperBound() {
        assertThat(PerfHistogram.bucketIndex(0)).isZero();
        assertThat(PerfHistogram.bucketIndex(50)).isZero();
        assertThat(PerfHistogram.bucketIndex(51)).isEqualTo(1);
        assertThat(PerfHistogram.bucketIndex(120_000)).isEqualTo(10);
        assertThat(PerfHistogram.bucketIndex(120_001)).isEqualTo(11);
        assertThat(PerfHistogram.bucketIndex(999_999)).isEqualTo(11);
    }

    @Test
    @DisplayName("P50/P95 按累计计数取桶上界")
    void percentileReturnsBucketUpperBound() {
        long[] counts = new long[PerfHistogram.BUCKET_COUNT];
        // 90% 落在 <=1000ms，10% 落在 <=2000ms
        counts[PerfHistogram.bucketIndex(900)] = 9;
        counts[PerfHistogram.bucketIndex(1_500)] = 1;

        assertThat(PerfHistogram.percentile(counts, 0.5)).isEqualTo(1_000);
        assertThat(PerfHistogram.percentile(counts, 0.95)).isEqualTo(2_000);
    }

    @Test
    @DisplayName("失败桶不计入成功分位数")
    void percentileIgnoresFailureBuckets() {
        long[] counts = PerfHistogram.empty();
        counts[PerfHistogram.bucketIndex(2_000)] = 2;
        counts[PerfHistogram.BUCKET_COUNT + PerfHistogram.bucketIndex(30_000)] = 100;

        assertThat(PerfHistogram.percentile(counts, 0.5)).isEqualTo(2_000);
        assertThat(PerfHistogram.percentile(counts, 0.95)).isEqualTo(2_000);
    }

    @Test
    @DisplayName("空样本返回 0")
    void emptySamplesReturnZero() {
        assertThat(PerfHistogram.percentile(new long[PerfHistogram.BUCKET_COUNT], 0.95)).isZero();
        assertThat(PerfHistogram.percentile(null, 0.95)).isZero();
    }

    @Test
    @DisplayName("全部落在最后一桶时用 maxMs 兜底")
    void lastBucketFallsBackToMax() {
        long[] counts = new long[PerfHistogram.BUCKET_COUNT];
        counts[PerfHistogram.BUCKET_COUNT - 1] = 3;

        assertThat(PerfHistogram.percentile(counts, 0.95)).isEqualTo(120_000);
        assertThat(PerfHistogram.percentile(counts, 0.95, 180_000)).isEqualTo(180_000);
    }

    @Test
    @DisplayName("JSON 往返保留 24 个计数")
    void jsonRoundTrip() {
        long[] counts = PerfHistogram.empty();
        counts[0] = 2;
        counts[PerfHistogram.ARRAY_SIZE - 1] = 5;

        long[] parsed = PerfHistogram.parseJson(PerfHistogram.toJson(counts));

        assertThat(parsed).hasSize(PerfHistogram.ARRAY_SIZE);
        assertThat(parsed[0]).isEqualTo(2);
        assertThat(parsed[PerfHistogram.ARRAY_SIZE - 1]).isEqualTo(5);
    }

    @Test
    @DisplayName("损坏的 JSON 按空直方图处理")
    void brokenJsonFallsBackToEmpty() {
        assertThat(PerfHistogram.parseJson("not-json")).containsOnly(0L);
        assertThat(PerfHistogram.parseJson("")).containsOnly(0L);
    }
}