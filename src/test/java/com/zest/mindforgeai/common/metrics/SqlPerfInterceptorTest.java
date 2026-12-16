package com.zest.mindforgeai.common.metrics;

import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Invocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("SQL 耗时拦截器")
class SqlPerfInterceptorTest {

    private final PerfMetricsProperties properties = new PerfMetricsProperties();

    @Test
    @DisplayName("按 Mapper 语句 id 记录耗时")
    void recordsMappedStatement() throws Throwable {
        Map.Entry<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> entry =
                intercept("com.zest.mindforgeai.mapper.ResumeMapper.selectById");

        assertThat(entry.getKey().type()).isEqualTo(PerfMetricType.SQL);
        assertThat(entry.getKey().name())
                .isEqualTo("com.zest.mindforgeai.mapper.ResumeMapper.selectById");
        assertThat(entry.getValue().sampleCount()).isEqualTo(1);
        assertThat(entry.getValue().successCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("指标自身落库的 SQL 不记录，避免自激")
    void ignoresMetricsMapper() throws Throwable {
        assertThat(intercept("com.zest.mindforgeai.mapper.PerfMetricBucketMapper.selectForUpdate"))
                .isNull();
        assertThat(intercept("com.zest.mindforgeai.mapper.PerfMetricBucketMapper.insert"))
                .isNull();
    }

    private Map.Entry<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> intercept(String statementId)
            throws Throwable {
        PerfMetricsRecorder fresh = new PerfMetricsRecorder(properties);
        SqlPerfInterceptor sqlInterceptor = new SqlPerfInterceptor(fresh, properties);

        MappedStatement statement = mock(MappedStatement.class);
        when(statement.getId()).thenReturn(statementId);
        Executor executor = mock(Executor.class);
        Method method = Executor.class.getMethod("update", MappedStatement.class, Object.class);

        sqlInterceptor.intercept(new Invocation(executor, method, new Object[]{statement, new Object()}));

        Map<PerfMetricKey, PerfMetricsRecorder.PerfSnapshot> drained =
                fresh.drainClosedMinutes(Long.MAX_VALUE);
        return drained.isEmpty() ? null : drained.entrySet().iterator().next();
    }
}