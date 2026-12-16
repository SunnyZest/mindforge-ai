-- 性能耗时分钟聚合桶。
--
-- 采集侧只在内存累加，定时任务每分钟把「已结束的分钟」落库；
-- 查询侧把同组多行的桶计数合并，算出近似 P50/P95。
--
-- histogram 是 24 元素 JSON 数组：
--   0-11  成功样本，分别落在 50/100/200/500/1000/2000/5000/10000/30000/60000/120000/∞ 毫秒桶
--   12-23 失败样本，桶边界同上
-- 失败样本单独计数，是为了让成功率耗时不污染正常调用的分位数。

CREATE TABLE `perf_metric_bucket` (
  `id` bigint NOT NULL COMMENT '主键',
  `metric_type` varchar(16) NOT NULL COMMENT 'AI_CALL / ASYNC_TASK / HTTP_API',
  `metric_name` varchar(255) NOT NULL COMMENT 'AI 场景 / 任务类型 / HTTP method+pattern',
  `bucket_start` datetime NOT NULL COMMENT '分钟桶起点（左闭）',
  `sample_count` bigint NOT NULL DEFAULT '0' COMMENT '调用次数',
  `success_count` bigint NOT NULL DEFAULT '0' COMMENT '成功次数',
  `failure_count` bigint NOT NULL DEFAULT '0' COMMENT '失败次数',
  `duration_sum_ms` bigint NOT NULL DEFAULT '0' COMMENT '所有样本耗时总和，用于精确均值',
  `max_ms` int NOT NULL DEFAULT '0' COMMENT '最大耗时',
  `histogram` json NOT NULL COMMENT '24 元素桶计数：0-11 成功，12-23 失败',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_perf_metric_bucket` (`metric_type`,`metric_name`,`bucket_start`),
  KEY `idx_perf_type_time` (`metric_type`,`bucket_start`),
  KEY `idx_perf_bucket_time` (`bucket_start`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='性能耗时分钟聚合桶';