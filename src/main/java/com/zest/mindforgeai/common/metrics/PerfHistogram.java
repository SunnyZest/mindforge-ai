package com.zest.mindforgeai.common.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

/**
 * 固定毫秒桶直方图。
 * <p>
 * 24 个计数：0-11 为成功样本，12-23 为失败样本，桶边界相同。
 * 查询时把多行的计数逐桶相加，再按累计计数取分位数 —— 误差不超过一个桶宽。
 */
@Slf4j
public final class PerfHistogram {

    public static final int BUCKET_COUNT = 12;
    public static final int ARRAY_SIZE = BUCKET_COUNT * 2;

    /** 每个桶的上界（毫秒）；最后一桶为 +∞，实际用 max_ms 兜底 */
    private static final long[] UPPER_BOUNDS_MS = {
            50, 100, 200, 500, 1_000, 2_000,
            5_000, 10_000, 30_000, 60_000, 120_000
    };

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PerfHistogram() {
    }

    /** 毫秒值落在哪个桶（0-11）。 */
    public static int bucketIndex(long durationMs) {
        long ms = Math.max(0, durationMs);
        for (int i = 0; i < UPPER_BOUNDS_MS.length; i++) {
            if (ms <= UPPER_BOUNDS_MS[i]) {
                return i;
            }
        }
        return BUCKET_COUNT - 1;
    }

    /** 成功桶的数组偏移；失败样本偏移 12。 */
    public static int offset(boolean success) {
        return success ? 0 : BUCKET_COUNT;
    }

    public static long[] empty() {
        return new long[ARRAY_SIZE];
    }

    /** 近似分位数：返回命中桶的上界；最后一桶用 maxMs 兜底。 */
    public static long percentile(long[] successCounts, double percentile, long maxMs) {
        if (successCounts == null || successCounts.length == 0) {
            return 0;
        }
        long total = 0;
        // 传入的可能是 24 元素完整直方图；分位数只看前 12 个成功桶
        for (int i = 0; i < successCounts.length && i < BUCKET_COUNT; i++) {
            total += Math.max(0, successCounts[i]);
        }
        if (total == 0) {
            return 0;
        }

        long rank = (long) Math.ceil(total * percentile);
        long cumulative = 0;
        for (int i = 0; i < successCounts.length && i < BUCKET_COUNT; i++) {
            cumulative += Math.max(0, successCounts[i]);
            if (cumulative >= rank) {
                if (i == BUCKET_COUNT - 1) {
                    return maxMs > UPPER_BOUNDS_MS[BUCKET_COUNT - 2]
                            ? maxMs
                            : UPPER_BOUNDS_MS[BUCKET_COUNT - 2];
                }
                return UPPER_BOUNDS_MS[i];
            }
        }
        return UPPER_BOUNDS_MS[BUCKET_COUNT - 2];
    }

    public static long percentile(long[] successCounts, double percentile) {
        return percentile(successCounts, percentile, 0);
    }

    public static String toJson(long[] counts) {
        try {
            return MAPPER.writeValueAsString(counts);
        } catch (Exception e) {
            log.warn("直方图序列化失败，按空处理：{}", e.getMessage());
            return "[]";
        }
    }

    /** 解析历史 JSON；长度不足时补齐，损坏时返回空数组。 */
    public static long[] parseJson(String json) {
        long[] counts = empty();
        if (json == null || json.isBlank()) {
            return counts;
        }
        try {
            long[] parsed = MAPPER.readValue(json, long[].class);
            if (parsed != null) {
                System.arraycopy(parsed, 0, counts, 0, Math.min(parsed.length, counts.length));
            }
        } catch (Exception e) {
            log.warn("直方图解析失败，按空处理：{}", e.getMessage());
        }
        return counts;
    }

    public static long[] copyOf(long[] source) {
        long[] copy = empty();
        if (source != null) {
            System.arraycopy(source, 0, copy, 0, Math.min(source.length, copy.length));
        }
        return copy;
    }
}