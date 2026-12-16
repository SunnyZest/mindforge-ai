package com.zest.mindforgeai.common.metrics;

import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Plugin;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.stereotype.Component;

import java.util.Properties;

/**
 * 按 Mapper 语句统计 SQL 耗时。
 * <p>
 * 指标自身的落库/查询必须排除，否则每次 flush 都会产生一条“统计 SQL 的 SQL”，
 * 既污染数据又形成自激。
 */
@Slf4j
@Component
@Intercepts({
        @Signature(type = Executor.class, method = "update",
                args = {MappedStatement.class, Object.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class,
                        CacheKey.class, BoundSql.class})
})
public class SqlPerfInterceptor implements Interceptor {

    private static final String EXCLUDED_PREFIX =
            "com.zest.mindforgeai.mapper.PerfMetricBucketMapper.";

    private final PerfMetricsRecorder recorder;
    private final PerfMetricsProperties properties;

    public SqlPerfInterceptor(PerfMetricsRecorder recorder, PerfMetricsProperties properties) {
        this.recorder = recorder;
        this.properties = properties;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        MappedStatement statement = (MappedStatement) invocation.getArgs()[0];
        if (!properties.isEnabled() || statement == null
                || statement.getId().startsWith(EXCLUDED_PREFIX)) {
            return invocation.proceed();
        }

        long start = System.nanoTime();
        boolean success = false;
        try {
            Object result = invocation.proceed();
            success = true;
            return result;
        } finally {
            recorder.record(PerfMetricType.SQL, statement.getId(),
                    (System.nanoTime() - start) / 1_000_000, success);
        }
    }

    @Override
    public Object plugin(Object target) {
        return Plugin.wrap(target, this);
    }

    @Override
    public void setProperties(Properties properties) {
        // 无自定义配置
    }
}