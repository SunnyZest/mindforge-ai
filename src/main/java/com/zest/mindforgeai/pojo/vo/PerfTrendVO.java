package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 某类指标的耗时趋势（按小时或按天）。 */
@Data
@Schema(description = "性能耗时趋势")
public class PerfTrendVO {

    @Schema(description = "yyyy-MM-dd 或 yyyy-MM-dd HH:00")
    private String time;

    private Long requests;

    private Long failedCount;

    private Long avgDurationMs;

    private Long p95Ms;
}