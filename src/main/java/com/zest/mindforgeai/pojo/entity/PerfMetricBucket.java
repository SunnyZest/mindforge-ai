package com.zest.mindforgeai.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 性能耗时分钟聚合桶（对应 perf_metric_bucket 表）。
 *
 * @author crx
 * @since 2026-12-16
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("perf_metric_bucket")
public class PerfMetricBucket implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String metricType;

    private String metricName;

    private LocalDateTime bucketStart;

    private Long sampleCount;

    private Long successCount;

    private Long failureCount;

    private Long durationSumMs;

    private Integer maxMs;

    /** 24 元素 JSON：0-11 成功桶，12-23 失败桶 */
    private String histogram;

    private LocalDateTime updatedAt;
}