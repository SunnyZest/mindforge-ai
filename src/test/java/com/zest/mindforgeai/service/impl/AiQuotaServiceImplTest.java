package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.AiQuotaProperties;
import com.zest.mindforgeai.pojo.vo.AiQuotaVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 配额闸门单元测试。
 * <p>
 * 重点不是「计数 +1」本身，而是几条容易写错的边界：
 * 缓存命中不该扣、超限必须抛 42901、Redis 挂了要放行而不是把 AI 功能整体打死。
 *
 * @author crx
 * @since 2026-12-05
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AI 调用配额测试")
class AiQuotaServiceImplTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private AbuseGuardService abuseGuardService;

    private AiQuotaProperties properties;
    private AiQuotaServiceImpl quotaService;

    @BeforeEach
    void setUp() {
        properties = new AiQuotaProperties();
        properties.setEnabled(true);
        properties.setDefaultDailyLimit(100);
        properties.setDailyLimits(Map.of(AiQuotaScene.CHAT, 3));
        quotaService = new AiQuotaServiceImpl(redis, properties, abuseGuardService);
    }

    @Test
    @DisplayName("未超限时正常放行，并在首次计数时设置过期时间")
    void underLimitPassesAndSetsTtlOnFirstHit() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(1L);

        quotaService.consume(AiQuotaScene.CHAT, 42L);

        verify(valueOperations).increment(anyString());
        verify(redis).expire(anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("超过日上限抛 42901，文案里带场景与上限")
    void overLimitThrowsTooManyRequests() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(4L);

        assertThatThrownBy(() -> quotaService.consume(AiQuotaScene.CHAT, 42L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode()))
                .hasMessageContaining("3");
    }

    @Test
    @DisplayName("非首次计数不重复设置过期时间，避免活跃用户永远等不到重置")
    void subsequentHitsDoNotRefreshTtl() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(2L);

        quotaService.consume(AiQuotaScene.CHAT, 42L);

        verify(redis, never()).expire(anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("总开关关闭时不访问 Redis，直接放行")
    void disabledQuotaSkipsRedis() {
        properties.setEnabled(false);

        quotaService.consume(AiQuotaScene.CHAT, 42L);

        verify(redis, never()).opsForValue();
    }

    @Test
    @DisplayName("场景上限配置为 0 表示不限，不计数")
    void zeroLimitMeansUnlimited() {
        properties.setDailyLimits(Map.of(AiQuotaScene.CHAT, 0));

        quotaService.consume(AiQuotaScene.CHAT, 42L);

        verify(redis, never()).opsForValue();
    }

    @Test
    @DisplayName("Redis 不可用时 fail-open：放行，不把 AI 功能整体打死")
    void redisFailureFailsOpen() {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));

        assertThatCode(() -> quotaService.consume(AiQuotaScene.CHAT, 42L))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("未单独配置的场景走默认上限")
    void unconfiguredSceneUsesDefaultLimit() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(100L);

        assertThatCode(() -> quotaService.consume(AiQuotaScene.SALARY_ESTIMATE, 42L))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("查询额度不扣次数，并算出剩余量")
    void currentUsageReportsRemaining() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn("2");

        List<AiQuotaVO> usage = quotaService.currentUsage(42L);

        assertThat(usage).hasSize(AiQuotaScene.ALL.size());
        AiQuotaVO chat = usage.stream()
                .filter(v -> AiQuotaScene.CHAT.equals(v.getScene()))
                .findFirst()
                .orElseThrow();
        assertThat(chat.getUsed()).isEqualTo(2);
        assertThat(chat.getLimit()).isEqualTo(3);
        assertThat(chat.getRemaining()).isEqualTo(1);
        verify(valueOperations, never()).increment(anyString());
    }

    @Test
    @DisplayName("Redis 抖动时额度查询返回空列表，不让首页跟着报错")
    void currentUsageFailsSoft() {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));

        assertThat(quotaService.currentUsage(42L)).isEmpty();
    }
}
