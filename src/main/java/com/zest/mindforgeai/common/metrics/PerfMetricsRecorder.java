package com.zest.mindforgeai.common.metrics;

import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * 耗时指标的内存采集器。
 * <p>
 * 热路径只做 ConcurrentHashMap + CAS 自增，不碰数据库；
 * 已结束的分钟由定时任务 {@code drainClosedMinutes} 摘走并落库。
 * 所有方法都不向业务抛异常。
 */
@Slf4j
@Component
public class PerfMetricsRecorder {

    /** 内存键上限：超过后丢弃新键，防止 DB 长时间不可用时撑爆堆 */
    private static final int MAX_KEYS = 20_000;
    private static final int MAX_NAME_LEN = 255;
    private static final long MINUTE_MS = 60_000L;

    private final PerfMetricsProperties properties;
    private final ConcurrentHashMap<PerfMetricKey, MinuteAccumulator> accumulators =
            new ConcurrentHashMap<>();
    private final AtomicLong lastOverflowWarnMinute = new AtomicLong(-1);

    public PerfMetricsRecorder(PerfMetricsProperties properties) {
        this.properties = properties;
    }

    public static long currentEpochMinute() {
        return System.currentTimeMillis() / MINUTE_MS;
    }

    public void recordAiCall(String path, long durationMs, boolean success) {
        record(PerfMetricType.AI_CALL, AiSceneNameResolver.fromPath(path), durationMs, success);
    }

    public void recordAsyncTask(String taskType, long durationMs, boolean success) {
        record(PerfMetricType.ASYNC_TASK, taskType, durationMs, success);
    }

    public void recordAsyncQueueWait(String taskType, long durationMs) {
        record(PerfMetricType.ASYNC_QUEUE, taskType, durationMs, true);
    }

    /** 流式对话首个内容 token 的等待时间。 */
    public void recordAiTtft(String path, long durationMs) {
        record(PerfMetricType.AI_TTFT, AiSceneNameResolver.fromPath(path), durationMs, true);
    }

    public void recordHttp(String method, String pattern, long durationMs, boolean success) {
        String name = StringUtils.hasText(pattern)
                ? (StringUtils.hasText(method) ? method.trim() : "HTTP") + " " + pattern.trim()
                : "UNKNOWN";
        record(PerfMetricType.HTTP_API, name, durationMs, success);
    }

    public void record(PerfMetricType type, String name, long durationMs, boolean success) {
        if (!properties.isEnabled()) {
            return;
        }
        recordAt(currentEpochMinute(), type, name, durationMs, success);
    }

    /** 指定分钟采集 —— 测试用，避免刚好跨分钟边界时断言不稳定。 */
    void recordAt(long minute, PerfMetricType type, String name, long durationMs, boolean success) {
        try {
            PerfMetricKey key = new PerfMetricKey(type, normalizeName(name), minute);
            MinuteAccumulator accumulator = accumulators.get(key);
            if (accumulator == null) {
                if (accumulators.size() >= MAX_KEYS) {
                    warnOverflowOnce(minute);
                    return;
                }
                accumulator = accumulators.computeIfAbsent(key, ignored -> new MinuteAccumulator());
            }
            accumulator.record(Math.max(0, durationMs), success);
        } catch (Exception e) {
            log.debug("[PerfMetrics] 采集异常已忽略：{}", e.getMessage());
        }
    }

    /** 摘走所有早于 currentMinute 的分钟桶；当前分钟留到下一轮。 */
    public Map<PerfMetricKey, PerfSnapshot> drainClosedMinutes(long currentMinute) {
        Map<PerfMetricKey, PerfSnapshot> drained = new HashMap<>();
        for (Map.Entry<PerfMetricKey, MinuteAccumulator> entry : accumulators.entrySet()) {
            PerfMetricKey key = entry.getKey();
            if (key.minute() < currentMinute
                    && accumulators.remove(key, entry.getValue())) {
                drained.put(key, entry.getValue().snapshot());
            }
        }
        return drained;
    }

    /** 落库失败时把快照合并回内存，等下一轮重试。 */
    public void restore(Map<PerfMetricKey, PerfSnapshot> snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        for (Map.Entry<PerfMetricKey, PerfSnapshot> entry : snapshot.entrySet()) {
            accumulators.computeIfAbsent(entry.getKey(), ignored -> new MinuteAccumulator())
                    .merge(entry.getValue());
        }
    }

    /** 仅用于测试：当前内存中尚未落库的键数量。 */
    int pendingKeyCount() {
        return accumulators.size();
    }

    private String normalizeName(String name) {
        String value = StringUtils.hasText(name) ? name.trim() : "UNKNOWN";
        return value.length() <= MAX_NAME_LEN ? value : value.substring(0, MAX_NAME_LEN);
    }

    private void warnOverflowOnce(long minute) {
        long last = lastOverflowWarnMinute.get();
        if (last != minute && lastOverflowWarnMinute.compareAndSet(last, minute)) {
            log.warn("[PerfMetrics] 内存指标键超过 {}，新键将被丢弃，请检查落库是否正常", MAX_KEYS);
        }
    }

    /** 一个分钟桶内的原子累加器。 */
    private static final class MinuteAccumulator {

        private final AtomicLong samples = new AtomicLong();
        private final AtomicLong successCount = new AtomicLong();
        private final AtomicLong failureCount = new AtomicLong();
        private final AtomicLong durationSumMs = new AtomicLong();
        private final AtomicLong maxMs = new AtomicLong();
        private final AtomicLongArray histogram = new AtomicLongArray(PerfHistogram.ARRAY_SIZE);

        void record(long durationMs, boolean success) {
            samples.incrementAndGet();
            if (success) {
                successCount.incrementAndGet();
            } else {
                failureCount.incrementAndGet();
            }
            durationSumMs.addAndGet(durationMs);
            maxMs.accumulateAndGet(durationMs, Math::max);
            histogram.incrementAndGet(PerfHistogram.offset(success)
                    + PerfHistogram.bucketIndex(durationMs));
        }

        PerfSnapshot snapshot() {
            long[] counts = new long[PerfHistogram.ARRAY_SIZE];
            for (int i = 0; i < counts.length; i++) {
                counts[i] = histogram.get(i);
            }
            return new PerfSnapshot(samples.get(), successCount.get(), failureCount.get(),
                    durationSumMs.get(), maxMs.get(), counts);
        }

        void merge(PerfSnapshot snapshot) {
            samples.addAndGet(snapshot.sampleCount());
            successCount.addAndGet(snapshot.successCount());
            failureCount.addAndGet(snapshot.failureCount());
            durationSumMs.addAndGet(snapshot.durationSumMs());
            maxMs.accumulateAndGet(snapshot.maxMs(), Math::max);
            for (int i = 0; i < snapshot.histogram().length; i++) {
                histogram.addAndGet(i, snapshot.histogram()[i]);
            }
        }
    }

    /** 落库用的不可变快照。 */
    public record PerfSnapshot(long sampleCount,
                               long successCount,
                               long failureCount,
                               long durationSumMs,
                               long maxMs,
                               long[] histogram) {
    }
}