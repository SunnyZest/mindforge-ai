package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.metrics.PerfHistogram;
import com.zest.mindforgeai.common.metrics.PerfMetricType;
import com.zest.mindforgeai.common.query.DateRangeSupport;
import com.zest.mindforgeai.mapper.PerfMetricBucketMapper;
import com.zest.mindforgeai.pojo.dto.PerfBucketCountRow;
import com.zest.mindforgeai.pojo.dto.PerfTotalsRow;
import com.zest.mindforgeai.pojo.vo.PerfBreakdownVO;
import com.zest.mindforgeai.pojo.vo.PerfTrendVO;
import com.zest.mindforgeai.pojo.vo.PerfTypeSummaryVO;
import com.zest.mindforgeai.service.AdminMetricsService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 把分钟桶聚合行换算成管理端 VO：成功率、均值、P50/P95。 */
@Service
public class AdminMetricsServiceImpl implements AdminMetricsService {

    private static final int MAX_DAYS = 90;
    /** 范围不超过 2 天时按小时画趋势，否则按天 */
    private static final int HOUR_GRANULARITY_MAX_DAYS = 2;

    private final PerfMetricBucketMapper bucketMapper;

    public AdminMetricsServiceImpl(PerfMetricBucketMapper bucketMapper) {
        this.bucketMapper = bucketMapper;
    }

    @Override
    public List<PerfTypeSummaryVO> summary(LocalDate from, LocalDate to) {
        DateRangeSupport.DateRange range = DateRangeSupport.of(
                from, to, DateRangeSupport.DEFAULT_DAYS, MAX_DAYS);
        Map<String, PerfTotalsRow> totals = bucketMapper
                .selectTotalsByType(range.from(), range.to()).stream()
                .collect(Collectors.toMap(PerfTotalsRow::getName, Function.identity()));
        Map<String, long[]> buckets = bucketMap(
                bucketMapper.selectBucketCountsByType(range.from(), range.to()));

        List<PerfTypeSummaryVO> result = new ArrayList<>(PerfMetricType.values().length);
        for (PerfMetricType type : PerfMetricType.values()) {
            Stats stats = stats(totals.get(type.name()), buckets.get(type.name()));
            PerfTypeSummaryVO vo = new PerfTypeSummaryVO();
            vo.setType(type.name());
            vo.setRequests(stats.requests());
            vo.setSuccessCount(stats.successCount());
            vo.setFailedCount(stats.failedCount());
            vo.setSuccessRate(stats.successRate());
            vo.setAvgDurationMs(stats.avgDurationMs());
            vo.setP50Ms(stats.p50Ms());
            vo.setP95Ms(stats.p95Ms());
            vo.setMaxMs(stats.maxMs());
            result.add(vo);
        }
        return result;
    }

    @Override
    public List<PerfBreakdownVO> breakdown(PerfMetricType type, LocalDate from, LocalDate to) {
        DateRangeSupport.DateRange range = DateRangeSupport.of(
                from, to, DateRangeSupport.DEFAULT_DAYS, MAX_DAYS);
        List<PerfTotalsRow> totals = bucketMapper.selectTotalsByName(
                type.name(), range.from(), range.to());
        Map<String, long[]> buckets = bucketMap(bucketMapper.selectBucketCountsByName(
                type.name(), range.from(), range.to()));

        return totals.stream().map(row -> {
            Stats stats = stats(row, buckets.get(row.getName()));
            PerfBreakdownVO vo = new PerfBreakdownVO();
            vo.setName(row.getName());
            vo.setRequests(stats.requests());
            vo.setFailedCount(stats.failedCount());
            vo.setSuccessRate(stats.successRate());
            vo.setAvgDurationMs(stats.avgDurationMs());
            vo.setP50Ms(stats.p50Ms());
            vo.setP95Ms(stats.p95Ms());
            vo.setMaxMs(stats.maxMs());
            return vo;
        }).toList();
    }

    @Override
    public List<PerfTrendVO> trend(PerfMetricType type, LocalDate from, LocalDate to) {
        DateRangeSupport.DateRange range = DateRangeSupport.of(
                from, to, DateRangeSupport.DEFAULT_DAYS, MAX_DAYS);
        boolean hourly = ChronoUnit.DAYS.between(
                range.from().toLocalDate(), range.to().toLocalDate()) <= HOUR_GRANULARITY_MAX_DAYS;

        List<PerfTotalsRow> totals = bucketMapper.selectTotalsByTime(
                type.name(), range.from(), range.to(), hourly);
        Map<String, long[]> buckets = bucketMap(bucketMapper.selectBucketCountsByTime(
                type.name(), range.from(), range.to(), hourly));

        return totals.stream().map(row -> {
            Stats stats = stats(row, buckets.get(row.getName()));
            PerfTrendVO vo = new PerfTrendVO();
            vo.setTime(row.getName());
            vo.setRequests(stats.requests());
            vo.setFailedCount(stats.failedCount());
            vo.setAvgDurationMs(stats.avgDurationMs());
            vo.setP95Ms(stats.p95Ms());
            return vo;
        }).toList();
    }

    private Map<String, long[]> bucketMap(List<PerfBucketCountRow> rows) {
        Map<String, long[]> result = new HashMap<>();
        for (PerfBucketCountRow row : rows) {
            if (row.getBucketIndex() == null || row.getName() == null) {
                continue;
            }
            int index = row.getBucketIndex() - 1;
            if (index < 0 || index >= PerfHistogram.ARRAY_SIZE) {
                continue;
            }
            long[] counts = result.computeIfAbsent(row.getName(), ignored -> new long[PerfHistogram.ARRAY_SIZE]);
            counts[index] += row.getSampleCount() == null ? 0 : row.getSampleCount();
        }
        return result;
    }

    private Stats stats(PerfTotalsRow row, long[] buckets) {
        long requests = row == null || row.getSampleCount() == null ? 0 : row.getSampleCount();
        long success = row == null || row.getSuccessCount() == null ? 0 : row.getSuccessCount();
        long failure = row == null || row.getFailureCount() == null ? 0 : row.getFailureCount();
        long sum = row == null || row.getDurationSumMs() == null ? 0 : row.getDurationSumMs();
        long max = row == null || row.getMaxMs() == null ? 0 : row.getMaxMs();

        long avg = requests == 0 ? 0 : Math.round((double) sum / requests);
        double successRate = requests == 0 ? 0 : (double) success / requests;
        long[] histogram = buckets == null ? new long[PerfHistogram.ARRAY_SIZE] : buckets;
        // 分位数只看成功样本（前 12 个桶），失败请求的耗时单独看失败数
        long p50 = PerfHistogram.percentile(histogram, 0.5, max);
        long p95 = PerfHistogram.percentile(histogram, 0.95, max);
        return new Stats(requests, success, failure, successRate, avg, p50, p95, max);
    }

    private record Stats(long requests,
                         long successCount,
                         long failedCount,
                         double successRate,
                         long avgDurationMs,
                         long p50Ms,
                         long p95Ms,
                         long maxMs) {
    }
}