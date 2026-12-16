package com.zest.mindforgeai.common.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 性能耗时统计配置，对应 {@code mindforge.perf-metrics.*}。 */
@Data
@Component
@ConfigurationProperties(prefix = "mindforge.perf-metrics")
public class PerfMetricsProperties {

    /** 总开关；false 时采集与 HTTP 拦截全部跳过 */
    private boolean enabled = true;

    /** 分钟桶保留天数 */
    private int retentionDays = 90;

    /** 落库间隔（毫秒），同时作为 @Scheduled 的 fixedDelay */
    private long flushIntervalMs = 60_000L;

    /** 需要统计整体耗时的用户端接口路径 */
    private List<String> httpPatterns = new ArrayList<>(List.of(
            "/app/chat/**",
            "/app/conversations/**",
            "/app/interviews/**",
            "/app/resumes/**",
            "/app/jobs/**",
            "/app/salary/**",
            "/app/calendar/**",
            "/app/knowledge-bases/**",
            "/app/rag/**"));
}