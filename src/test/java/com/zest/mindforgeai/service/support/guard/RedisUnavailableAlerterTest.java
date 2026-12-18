package com.zest.mindforgeai.service.support.guard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.service.AlertService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("Redis 不可用告警")
class RedisUnavailableAlerterTest {

    private AlertService alertService;
    private RedisUnavailableAlerter alerter;

    @BeforeEach
    void setUp() {
        alertService = mock(AlertService.class);
        alerter = new RedisUnavailableAlerter(alertService, new ObjectMapper());
    }

    @Test
    @DisplayName("同一组件冷却期内重复失败只告警一次")
    void dedupesWithinCooldown() {
        alerter.alert("RATE_LIMIT", new RuntimeException("connection refused"));
        alerter.alert("RATE_LIMIT", new RuntimeException("connection refused"));
        alerter.alert("RATE_LIMIT", new RuntimeException("connection refused"));

        verify(alertService, times(1)).createFromAudit(
                isNull(), eq("REDIS_UNAVAILABLE"), eq("INFRA"), eq("RATE_LIMIT"),
                any(), eq(false), any());
    }

    @Test
    @DisplayName("不同组件各自独立告警")
    void alertsPerComponent() {
        alerter.alert("RATE_LIMIT", "down");
        alerter.alert("AUTH_GUARD", "down");

        verify(alertService).createFromAudit(
                isNull(), eq("REDIS_UNAVAILABLE"), eq("INFRA"), eq("RATE_LIMIT"),
                any(), eq(false), any());
        verify(alertService).createFromAudit(
                isNull(), eq("REDIS_UNAVAILABLE"), eq("INFRA"), eq("AUTH_GUARD"),
                any(), eq(false), any());
    }

    @Test
    @DisplayName("告警服务自身失败不影响调用方")
    void swallowsAlertFailure() {
        doThrow(new RuntimeException("db down")).when(alertService)
                .createFromAudit(any(), any(), any(), any(), any(), anyBoolean(), any());

        assertThatCode(() -> alerter.alert("AI_GUARD", "down"))
                .doesNotThrowAnyException();
    }
}