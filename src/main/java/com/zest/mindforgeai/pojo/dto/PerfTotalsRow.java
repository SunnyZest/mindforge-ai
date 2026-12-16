package com.zest.mindforgeai.pojo.dto;

import lombok.Data;

/** 聚合查询行：某分组的计数、耗时总和与最大值。 */
@Data
public class PerfTotalsRow {

    /** 分组名：metric_type / metric_name / 时间桶 */
    private String name;

    private Long sampleCount;

    private Long successCount;

    private Long failureCount;

    private Long durationSumMs;

    private Long maxMs;
}