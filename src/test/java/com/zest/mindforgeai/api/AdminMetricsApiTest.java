package com.zest.mindforgeai.api;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.zest.mindforgeai.common.metrics.PerfHistogram;
import com.zest.mindforgeai.support.AbstractApiTest;
import com.zest.mindforgeai.support.ApiResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 管理端：性能耗时统计。
 *
 * <p>数据直接插 {@code perf_metric_bucket}，精确控制桶起点和直方图；
 * 采集与落库链路由 {@code PerfMetricsRecorderTest} 和手工验证覆盖。
 */
@DisplayName("管理端 - 性能耗时")
class AdminMetricsApiTest extends AbstractApiTest {

    private static final String PATH = "/admin/metrics";

    private long insertBucket(String type, String name, int minutesAgo,
                              long success, long failure, long durationSumMs, int maxMs,
                              long[] histogram) {
        long id = IdWorker.getId();
        jdbc.update("""
                INSERT INTO perf_metric_bucket
                    (id, metric_type, metric_name, bucket_start,
                     sample_count, success_count, failure_count,
                     duration_sum_ms, max_ms, histogram, updated_at)
                VALUES (?, ?, ?, DATE_SUB(NOW(), INTERVAL ? MINUTE),
                        ?, ?, ?, ?, ?, ?, NOW())
                """, id, type, name, minutesAgo,
                success + failure, success, failure, durationSumMs, maxMs,
                PerfHistogram.toJson(histogram));
        return id;
    }

    private static long[] histogram(int successBucket, long successCount,
                                    int failureBucket, long failureCount) {
        long[] counts = PerfHistogram.empty();
        counts[PerfHistogram.offset(true) + successBucket] += successCount;
        counts[PerfHistogram.offset(false) + failureBucket] += failureCount;
        return counts;
    }

    // ---------- 鉴权 ----------

    @Test
    @DisplayName("不带 token → 401")
    void requiresAuth() {
        super.get(PATH + "/summary", null).assertHttpStatus(401);
    }

    @Test
    @DisplayName("普通用户 → 403")
    void normalUserIsForbidden() {
        super.get(PATH + "/summary", loginAsUser()).assertHttpStatus(403);
        super.get(PATH + "/breakdown?type=AI_CALL", loginAsUser()).assertHttpStatus(403);
        super.get(PATH + "/trend?type=AI_CALL", loginAsUser()).assertHttpStatus(403);
    }

    // ---------- 空数据 ----------

    @Test
    @DisplayName("空数据：三类概览补 0，明细与趋势是空数组")
    void emptyDataReturnsZeros() {
        ApiResult result = super.get(PATH + "/summary", loginAsAdmin())
                .assertSuccess().assertCamelCase();

        assertThat(result.data()).hasSize(6);
        for (var item : result.data()) {
            assertThat(item.path("requests").asLong()).isZero();
            assertThat(item.path("successRate").asDouble()).isZero();
            assertThat(item.path("avgDurationMs").asLong()).isZero();
        }
        assertThat(super.get(PATH + "/breakdown?type=AI_CALL", loginAsAdmin())
                .assertSuccess().data().isArray()).isTrue();
        assertThat(super.get(PATH + "/trend?type=AI_CALL", loginAsAdmin())
                .assertSuccess().data().isArray()).isTrue();
    }

    // ---------- 概览 ----------

    @Test
    @DisplayName("概览：次数 / 成功率 / 均值 / P50 / P95")
    void summaryAggregates() {
        // 成功 2 次：1000ms、2000ms；失败 1 次：3000ms
        insertBucket("AI_CALL", "RAG_CHAT", 5, 2, 1, 6_000, 3_000,
                histogram(PerfHistogram.bucketIndex(2_000),
                        2, PerfHistogram.bucketIndex(3_000), 1));

        ApiResult result = super.get(PATH + "/summary", loginAsAdmin())
                .assertSuccess().assertCamelCase();

        assertThat(result.data()).hasSize(6);
        var ai = result.data().get(0);
        assertThat(ai.path("type").asText()).isEqualTo("AI_CALL");
        assertThat(ai.path("requests").asLong()).isEqualTo(3);
        assertThat(ai.path("successCount").asLong()).isEqualTo(2);
        assertThat(ai.path("failedCount").asLong()).isEqualTo(1);
        assertThat(ai.path("successRate").asDouble()).isCloseTo(2.0 / 3.0, within(0.0001));
        assertThat(ai.path("avgDurationMs").asLong()).isEqualTo(2_000);
        // 成功样本都落在 2000ms 桶
        assertThat(ai.path("p50Ms").asLong()).isEqualTo(2_000);
        assertThat(ai.path("p95Ms").asLong()).isEqualTo(2_000);
        assertThat(ai.path("maxMs").asLong()).isEqualTo(3_000);
    }

    // ---------- 明细 ----------

    @Test
    @DisplayName("明细：按请求数倒序，并带上失败数")
    void breakdownSortsByRequests() {
        insertBucket("AI_CALL", "RESUMES_PARSE", 5, 1, 0, 500, 500,
                histogram(PerfHistogram.bucketIndex(500), 1, 0, 0));
        insertBucket("AI_CALL", "RAG_CHAT", 5, 3, 0, 3_000, 1_000,
                histogram(PerfHistogram.bucketIndex(1_000), 3, 0, 0));
        insertBucket("AI_CALL", "RAG_CHAT", 6, 1, 1, 2_000, 1_000,
                histogram(PerfHistogram.bucketIndex(1_000), 1,
                        PerfHistogram.bucketIndex(1_000), 1));

        ApiResult result = super.get(PATH + "/breakdown?type=AI_CALL", loginAsAdmin())
                .assertSuccess().assertCamelCase();

        assertThat(result.data()).hasSize(2);
        assertThat(result.data().get(0).path("name").asText()).isEqualTo("RAG_CHAT");
        assertThat(result.data().get(0).path("requests").asLong()).isEqualTo(5);
        assertThat(result.data().get(0).path("failedCount").asLong()).isEqualTo(1);
        assertThat(result.data().get(1).path("name").asText()).isEqualTo("RESUMES_PARSE");
        assertThat(result.data().get(1).path("requests").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("SQL 维度：按 Mapper 语句聚合")
    void sqlBreakdown() {
        insertBucket("SQL", "com.zest.mindforgeai.mapper.ResumeMapper.selectById",
                5, 3, 0, 300, 150,
                histogram(PerfHistogram.bucketIndex(150), 3, 0, 0));

        ApiResult result = super.get(PATH + "/breakdown?type=SQL", loginAsAdmin())
                .assertSuccess().assertCamelCase();

        assertThat(result.data()).hasSize(1);
        assertThat(result.data().get(0).path("name").asText())
                .isEqualTo("com.zest.mindforgeai.mapper.ResumeMapper.selectById");
        assertThat(result.data().get(0).path("requests").asLong()).isEqualTo(3);
        assertThat(result.data().get(0).path("avgDurationMs").asLong()).isEqualTo(100);
    }

    // ---------- 趋势 ----------

    @Test
    @DisplayName("趋势：默认 7 天按天聚合")
    void trendGroupsByDay() {
        insertBucket("ASYNC_TASK", "RESUME_OPTIMIZE", 1, 1, 0, 10_000, 10_000,
                histogram(PerfHistogram.bucketIndex(10_000), 1, 0, 0));
        insertBucket("ASYNC_TASK", "RESUME_OPTIMIZE", 1_440, 2, 0, 20_000, 10_000,
                histogram(PerfHistogram.bucketIndex(10_000), 2, 0, 0));

        ApiResult result = super.get(PATH + "/trend?type=ASYNC_TASK", loginAsAdmin())
                .assertSuccess().assertCamelCase();

        assertThat(result.data()).hasSize(2);
        for (var point : result.data()) {
            assertThat(point.path("time").asText())
                    .matches("\\d{4}-\\d{2}-\\d{2}");
            assertThat(point.path("avgDurationMs").asLong()).isEqualTo(10_000);
        }
    }

    @Test
    @DisplayName("趋势：单日范围按小时聚合")
    void trendGroupsByHourForOneDay() {
        insertBucket("HTTP_API", "GET /app/chat", 1, 1, 0, 300, 300,
                histogram(PerfHistogram.bucketIndex(300), 1, 0, 0));

        String today = LocalDate.now().format(DateTimeFormatter.ISO_DATE);
        ApiResult result = super.get(PATH + "/trend?type=HTTP_API&from=" + today + "&to=" + today,
                loginAsAdmin()).assertSuccess();

        assertThat(result.data()).hasSize(1);
        assertThat(result.data().get(0).path("time").asText())
                .matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:00");
    }

    // ---------- 参数校验 ----------

    @Test
    @DisplayName("开始日期晚于结束日期 → 40001")
    void reversedRangeRejected() {
        super.get(PATH + "/summary?from=2026-12-16&to=2026-12-10", loginAsAdmin())
                .assertCode(40001);
    }

    @Test
    @DisplayName("查询范围超过 90 天 → 40001")
    void tooWideRangeRejected() {
        super.get(PATH + "/summary?from=2020-01-01&to=2026-12-16", loginAsAdmin())
                .assertCode(40001);
    }
}