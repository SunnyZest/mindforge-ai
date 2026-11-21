package com.zest.mindforgeai.common.lock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分布式排他锁模板单元测试。
 *
 * @author crx
 * @since 2026-11-21
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Redis 分布式锁模板测试")
class DistributedLockTemplateTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private DistributedLockTemplate lockTemplate;

    @BeforeEach
    void setUp() {
        lockTemplate = new DistributedLockTemplate(redis);
    }

    @Test
    @DisplayName("成功获取锁时执行任务并在 finally 块中释放锁")
    void executesAndReleasesLockOnSuccess() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("test-lock"), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(Boolean.TRUE);

        AtomicBoolean executed = new AtomicBoolean(false);
        boolean result = lockTemplate.executeWithLock("test-lock", Duration.ofSeconds(30), () -> executed.set(true));

        assertThat(result).isTrue();
        assertThat(executed.get()).isTrue();
        verify(redis).execute(any(DefaultRedisScript.class), eq(List.of("test-lock")), anyString());
    }

    @Test
    @DisplayName("未获取到锁时安全跳过执行且不触发释放")
    void skipsExecutionWhenLockNotAcquired() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("test-lock"), anyString(), eq(Duration.ofSeconds(30))))
                .thenReturn(Boolean.FALSE);

        AtomicBoolean executed = new AtomicBoolean(false);
        boolean result = lockTemplate.executeWithLock("test-lock", Duration.ofSeconds(30), () -> executed.set(true));

        assertThat(result).isFalse();
        assertThat(executed.get()).isFalse();
        verify(redis, never()).execute(any(DefaultRedisScript.class), any(), any());
    }

    @Test
    @DisplayName("Redis 异常时降级执行本地任务，保障集群调度不瘫痪")
    void degradesGracefullyOnRedisException() {
        when(redis.opsForValue()).thenThrow(new RedisSystemException("Redis unavailable", new RuntimeException()));

        AtomicBoolean executed = new AtomicBoolean(false);
        boolean result = lockTemplate.executeWithLock("test-lock", Duration.ofSeconds(30), () -> executed.set(true));

        assertThat(result).isTrue();
        assertThat(executed.get()).isTrue();
    }
}
