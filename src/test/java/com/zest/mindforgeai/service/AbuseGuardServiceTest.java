package com.zest.mindforgeai.service;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.AiGuardProperties;
import com.zest.mindforgeai.common.properties.GuardRedisProperties;
import com.zest.mindforgeai.service.impl.AbuseGuardServiceImpl;
import com.zest.mindforgeai.service.support.guard.AiKillSwitch;
import com.zest.mindforgeai.service.support.guard.AiQuotaGuard;
import com.zest.mindforgeai.service.support.guard.GuardRedisSupport;
import com.zest.mindforgeai.service.support.guard.IpAbuseGuard;
import com.zest.mindforgeai.service.support.guard.RedisUnavailableAlerter;
import com.zest.mindforgeai.service.support.guard.StreamSlotGuard;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新增的成本防护闸门单测。
 * <p>
 * 只覆盖「不依赖真实 Redis」的决策分支：kill switch、域名黑名单、
 * 分钟级限流、IP 日限、并发槽位。真正的计数器 TTL / Lua 原子性由集成测试覆盖。
 *
 * @author crx
 * @since 2026-12-10
 */
@DisplayName("AI 成本防护闸门测试")
class AbuseGuardServiceTest {

    private StringRedisTemplate guardRedis;
    private StringRedisTemplate mainRedis;
    private ValueOperations<String, String> valueOperations;
    private UserService userService;
    private AiGuardProperties properties;
    private AbuseGuardService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        guardRedis = mock(StringRedisTemplate.class);
        mainRedis = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        userService = mock(UserService.class);

        properties = new AiGuardProperties();
        properties.setEnabled(true);
        GuardRedisProperties guardRedisProperties = new GuardRedisProperties();

        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        RedisUnavailableAlerter alerter = mock(RedisUnavailableAlerter.class);
        GuardRedisSupport redisSupport = new GuardRedisSupport(guardRedis, mainRedis, meterRegistry, alerter);
        AiKillSwitch killSwitch = new AiKillSwitch(redisSupport, properties);
        AiQuotaGuard aiQuotaGuard = new AiQuotaGuard(
                redisSupport, properties, userService, killSwitch, meterRegistry);
        IpAbuseGuard ipAbuseGuard = new IpAbuseGuard(redisSupport, properties);
        StreamSlotGuard streamSlotGuard = new StreamSlotGuard(redisSupport, properties);
        service = new AbuseGuardServiceImpl(aiQuotaGuard, ipAbuseGuard, streamSlotGuard,
                killSwitch, redisSupport, properties, guardRedisProperties);
    }

    @Test
    @DisplayName("kill switch 打开时直接拒绝，返回 50302")
    void killSwitchRejects() {
        properties.setKillSwitch(true);

        assertThatThrownBy(() -> service.assertAiAllowed("CHAT", 1L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode())
                        .isEqualTo(ErrorCode.AI_GUARD_DISABLED.getCode()));
    }

    @Test
    @DisplayName("邮箱域名黑名单命中时拒绝注册")
    void blockedEmailDomainRejects() {
        properties.setBlockedEmailDomains(List.of("disposable.example"));

        assertThatThrownBy(() -> service.assertEmailDomainAllowed("a@sub.disposable.example"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID.getCode()));
    }

    @Test
    @DisplayName("分钟级令牌桶拒绝时抛 42901，且不再检查后续预算")
    @SuppressWarnings("unchecked")
    void perMinuteLimitRejects() {
        properties.setNewAccountCooldownMinutes(0);
        when(guardRedis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(guardRedis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenReturn(0L);

        assertThatThrownBy(() -> service.assertAiAllowed("CHAT", 1L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode()));
    }

    @Test
    @DisplayName("同一 IP 注册日限触发时抛 42901")
    void registrationIpDailyCapRejects() {
        properties.setRegistrationDailyPerIp(20);
        when(guardRedis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString(), eq(1L))).thenReturn(21L);
        when(guardRedis.expire(anyString(), any(Duration.class))).thenReturn(true);

        assertThatThrownBy(() -> service.checkRegistrationIp("1.2.3.4"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode()));
    }

    @Test
    @DisplayName("并发流式槽位超过上限时拒绝，并回退一次计数")
    void streamSlotRejectsWhenFull() {
        properties.setStreamMaxPerUser(2);
        when(guardRedis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(3L);
        when(valueOperations.decrement(anyString())).thenReturn(2L);

        assertThat(service.tryAcquireStreamSlot(1L)).isFalse();
        verify(valueOperations).decrement(anyString());
    }

    @Test
    @DisplayName("并发流式槽位未满时放行并设置 TTL")
    void streamSlotAcquiresOnFirstSlot() {
        properties.setStreamMaxPerUser(2);
        when(guardRedis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(guardRedis.expire(anyString(), any(Duration.class))).thenReturn(true);

        assertThat(service.tryAcquireStreamSlot(1L)).isTrue();
        verify(guardRedis).expire(anyString(), any(Duration.class));
    }
}