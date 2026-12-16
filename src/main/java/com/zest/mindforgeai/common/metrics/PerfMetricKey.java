package com.zest.mindforgeai.common.metrics;

/** 指标聚合键：类型 + 名称 + 分钟（epoch minute）。 */
public record PerfMetricKey(PerfMetricType type, String name, long minute) {
}