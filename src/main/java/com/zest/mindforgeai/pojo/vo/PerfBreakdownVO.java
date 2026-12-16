package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 某类指标按名称（场景 / 任务类型 / 接口）拆分的耗时明细。 */
@Data
@Schema(description = "性能耗时名称明细")
public class PerfBreakdownVO {

    @Schema(description = "AI 场景 / 任务类型 / HTTP method+pattern")
    private String name;

    private Long requests;

    private Long failedCount;

    /** 0~1 的小数，前端自行乘 100 展示 */
    private Double successRate;

    private Long avgDurationMs;

    private Long p50Ms;

    private Long p95Ms;

    private Long maxMs;
}