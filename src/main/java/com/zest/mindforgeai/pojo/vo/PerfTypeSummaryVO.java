package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 某类指标的区间概览（管理端）。 */
@Data
@Schema(description = "性能耗时类型概览")
public class PerfTypeSummaryVO {

    @Schema(description = "AI_CALL / ASYNC_TASK / HTTP_API")
    private String type;

    @Schema(description = "调用次数")
    private Long requests;

    private Long successCount;

    private Long failedCount;

    /** 0~1 的小数，前端自行乘 100 展示 */
    private Double successRate;

    @Schema(description = "平均耗时（毫秒）")
    private Long avgDurationMs;

    private Long p50Ms;

    private Long p95Ms;

    private Long maxMs;
}