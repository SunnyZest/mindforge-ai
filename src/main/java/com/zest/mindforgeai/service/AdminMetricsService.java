package com.zest.mindforgeai.service;

import com.zest.mindforgeai.common.metrics.PerfMetricType;
import com.zest.mindforgeai.pojo.vo.PerfBreakdownVO;
import com.zest.mindforgeai.pojo.vo.PerfTrendVO;
import com.zest.mindforgeai.pojo.vo.PerfTypeSummaryVO;

import java.time.LocalDate;
import java.util.List;

/** 管理端性能耗时统计查询。 */
public interface AdminMetricsService {

    List<PerfTypeSummaryVO> summary(LocalDate from, LocalDate to);

    List<PerfBreakdownVO> breakdown(PerfMetricType type, LocalDate from, LocalDate to);

    List<PerfTrendVO> trend(PerfMetricType type, LocalDate from, LocalDate to);
}