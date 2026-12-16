package com.zest.mindforgeai.pojo.dto;

import lombok.Data;

/** 聚合查询行：某分组某个直方图桶的计数。 */
@Data
public class PerfBucketCountRow {

    /** 分组名：metric_type / metric_name / 时间桶 */
    private String name;

    /** JSON_TABLE 的序号，从 1 开始；Java 侧需减 1 */
    private Integer bucketIndex;

    private Long sampleCount;
}