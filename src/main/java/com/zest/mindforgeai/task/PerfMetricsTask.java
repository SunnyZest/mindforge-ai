package com.zest.mindforgeai.task;

import com.zest.mindforgeai.common.lock.DistributedLockTemplate;
import com.zest.mindforgeai.common.metrics.PerfHistogram;
import com.zest.mindforgeai.common.metrics.PerfMetricKey;
import com.zest.mindforgeai.common.metrics.PerfMetricsRecorder;
import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import com.zest.mindforgeai.mapper.PerfMetricBucketMapper;
import com.zest.mindforgeai.pojo.entity.PerfMetricBucket;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

/**
 * 性能耗时分钟桶的落库与清理。
 * <p>
 * 采集只在内存里累加；这里每分钟把已经结束的分钟写入数据库，
 * 当前分钟留到下一轮，避免读到一半的桶。
 */
@Slf4j
@Component
public class PerfMetricsTask {

    private static final String LOCK_FLUSH = "mf:lock:task:perf-flush";
    private static final String LOCK_CLEANUP = "mf:lock:task:perf-cleanup";

    private final PerfMetricsRecorder recorder;
    private final PerfMetricBucketMapper bucketMapper;
    private final PerfMetricsProperties properties;
    private final DistributedLockTemplate lockTemplate;
    private final TransactionTemplate transactionTemplate;

    public PerfMetricsTask(PerfMetricsRecorder recorder,
                           PerfMetricBucketMapper bucketMapper,
                           PerfMetricsProperties properties,
                           DistributedLockTemplate lockTemplate,
                           TransactionTemplate transactionTemplate) {
        this.recorder = recorder;
        this.bucketMapper = bucketMapper;
        this.properties = properties;
        this.lockTemplate = lockTemplate;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(fixedDelayString = "${mindforge.perf-metrics.flush-interval-ms:60000}",
            initialDelay = 60_000)
    public void flush() {
        if (!properties.isEnabled()) {
            return;
        }
        lockTemplate.executeWithLock(LOCK_FLUSH, Duration.ofSeconds(30), this::flushClosedMinutes);
    }

    @Scheduled(cron = "0 20 3 * * *")
    public void cleanup() {
        if (!properties.isEnabled()) {
            return;
        }
        lockTemplate.executeWithLock(LOCK_CLEANUP, Duration.ofMinutes(10), () -> {
            try {
                LocalDateTime threshold = LocalDateTime.now()
                        .minusDays(properties.getRetentionDays());
                int deleted = bucketMapper.deleteBefore(threshold);
                if (deleted > 0) {
                    log.info("[method=cleanup] 清理性能指标 bucket_start<{} 共 {} 行", threshold, deleted);
                }
            } catch (Exception e) {
                log.error("[method=cleanup] 清理性能指标失败", e);
            }
        });
    }

    /** 正常关停时尽量把最后一分钟的数据刷下去；失败也不阻塞停机。 */
    @PreDestroy
    public void flushOnShutdown() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            flushClosedMinutes();
        } catch (Exception e) {
            log.warn("[PerfMetrics] 关停时落库失败：{}", e.getMessage());
        }
    }

    private void flushClosedMinutes() {
        Map<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> drained =
                recorder.drainClosedMinutes(PerfMetricsRecorder.currentEpochMinute());
        if (drained.isEmpty()) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(tx -> drained
                    .forEach((key, snapshot) -> persist(key, snapshot)));
        } catch (Exception e) {
            recorder.restore(drained);
            log.error("[PerfMetrics] 落库失败，数据已退回内存等待重试：{}", e.getMessage(), e);
        }
    }

    private void persist(PerfMetricKey key, PerfMetricsRecorder.PerfSnapshot snapshot) {
        LocalDateTime bucketStart = LocalDateTime.ofInstant(
                Instant.ofEpochSecond(key.minute() * 60L), ZoneId.systemDefault());

        PerfMetricBucket existing = bucketMapper.selectForUpdate(
                key.type().name(), key.name(), bucketStart);
        if (existing == null) {
            PerfMetricBucket row = new PerfMetricBucket()
                    .setMetricType(key.type().name())
                    .setMetricName(key.name())
                    .setBucketStart(bucketStart)
                    .setSampleCount(snapshot.sampleCount())
                    .setSuccessCount(snapshot.successCount())
                    .setFailureCount(snapshot.failureCount())
                    .setDurationSumMs(snapshot.durationSumMs())
                    .setMaxMs(capMax(snapshot.maxMs()))
                    .setHistogram(PerfHistogram.toJson(snapshot.histogram()));
            try {
                bucketMapper.insert(row);
                return;
            } catch (DuplicateKeyException e) {
                // 另一个实例刚好插入了同一分钟，退回合并路径
                PerfMetricBucket concurrent = bucketMapper.selectForUpdate(
                        key.type().name(), key.name(), bucketStart);
                if (concurrent == null) {
                    throw e;
                }
                existing = concurrent;
            }
        }
        mergeAndUpdate(existing, snapshot);
    }

    private void mergeAndUpdate(PerfMetricBucket target, PerfMetricsRecorder.PerfSnapshot snapshot) {
        long[] histogram = PerfHistogram.parseJson(target.getHistogram());
        for (int i = 0; i < histogram.length && i < snapshot.histogram().length; i++) {
            histogram[i] += snapshot.histogram()[i];
        }

        int maxMs = Math.max(
                target.getMaxMs() == null ? 0 : target.getMaxMs(),
                capMax(snapshot.maxMs()));

        bucketMapper.updateById(new PerfMetricBucket()
                .setId(target.getId())
                .setSampleCount(nullToZero(target.getSampleCount()) + snapshot.sampleCount())
                .setSuccessCount(nullToZero(target.getSuccessCount()) + snapshot.successCount())
                .setFailureCount(nullToZero(target.getFailureCount()) + snapshot.failureCount())
                .setDurationSumMs(nullToZero(target.getDurationSumMs()) + snapshot.durationSumMs())
                .setMaxMs(maxMs)
                .setHistogram(PerfHistogram.toJson(histogram)));
    }

    private static long nullToZero(Long value) {
        return value == null ? 0L : value;
    }

    /** max_ms 是 int 列；超长请求（如 660 秒超时）也不可能溢出，但仍夹一下。 */
    private static int capMax(long maxMs) {
        return (int) Math.min(Math.max(0, maxMs), Integer.MAX_VALUE);
    }
}