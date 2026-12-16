package com.zest.mindforgeai.common.metrics;

/** 耗时统计维度。 */
public enum PerfMetricType {

    /** Java → Python AI 服务调用（含流式） */
    AI_CALL,

    /** 异步长任务（出题、报告、简历优化、岗位匹配） */
    ASYNC_TASK,

    /** 用户端关键 HTTP 接口 */
    HTTP_API,

    /** MyBatis Mapper 语句（不含指标自身的落库/查询） */
    SQL
}