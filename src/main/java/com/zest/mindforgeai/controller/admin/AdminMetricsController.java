package com.zest.mindforgeai.controller.admin;

import com.zest.mindforgeai.common.metrics.PerfMetricType;
import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.vo.PerfBreakdownVO;
import com.zest.mindforgeai.pojo.vo.PerfTrendVO;
import com.zest.mindforgeai.pojo.vo.PerfTypeSummaryVO;
import com.zest.mindforgeai.service.AdminMetricsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 管理端：性能耗时统计。
 *
 * <p>数据来自 Java 侧埋点按分钟聚合的 {@code perf_metric_bucket}：
 * AI 调用、异步长任务、关键 HTTP 接口。日期不传默认最近 7 天，最多查 90 天。
 */
@Tag(name = "管理端-性能耗时")
@RestController
@RequestMapping("/admin/metrics")
public class AdminMetricsController {

    private final AdminMetricsService metricsService;

    public AdminMetricsController(AdminMetricsService metricsService) {
        this.metricsService = metricsService;
    }

    @Operation(summary = "三类指标概览")
    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('admin:usage:read')")
    public Result<List<PerfTypeSummaryVO>> summary(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return Result.success(metricsService.summary(from, to));
    }

    @Operation(summary = "按场景/任务/接口拆分的耗时明细")
    @GetMapping("/breakdown")
    @PreAuthorize("hasAuthority('admin:usage:read')")
    public Result<List<PerfBreakdownVO>> breakdown(
            @RequestParam PerfMetricType type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return Result.success(metricsService.breakdown(type, from, to));
    }

    @Operation(summary = "按小时/天的耗时趋势")
    @GetMapping("/trend")
    @PreAuthorize("hasAuthority('admin:usage:read')")
    public Result<List<PerfTrendVO>> trend(
            @RequestParam PerfMetricType type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return Result.success(metricsService.trend(type, from, to));
    }
}