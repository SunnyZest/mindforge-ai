package com.zest.mindforgeai.service.support.guard;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * 防护组件共用的 Redis 访问层：guard Redis 优先、失败回退主 Redis，
 * 以及令牌桶脚本、计数器与拒绝指标。
 */
@Slf4j
@Component
public class GuardRedisSupport {

    static final Duration COUNTER_TTL = Duration.ofDays(2);

    /** 按用户+场景的令牌桶（原子执行）。 */
    private static final RedisScript<Long> TOKEN_BUCKET_SCRIPT = new DefaultRedisScript<>("""
            local data = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local ts = tonumber(data[2])
            local capacity = tonumber(ARGV[1])
            local refill = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])

            if tokens == nil then
                tokens = capacity
                ts = now
            end

            local delta = now - ts
            if delta > 0 then
                tokens = math.min(capacity, tokens + delta * refill)
                ts = now
            end

            local allowed = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            end

            redis.call('HMSET', KEYS[1], 'tokens', tokens, 'ts', ts)
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[4]))
            return allowed
            """, Long.class);

    private static final String ALERT_COMPONENT = "AI_GUARD";

    private final StringRedisTemplate guardRedis;
    private final StringRedisTemplate mainRedis;
    private final MeterRegistry meterRegistry;
    private final RedisUnavailableAlerter redisAlerter;

    public GuardRedisSupport(@Qualifier("guardStringRedisTemplate") StringRedisTemplate guardRedis,
                             StringRedisTemplate mainRedis,
                             MeterRegistry meterRegistry,
                             RedisUnavailableAlerter redisAlerter) {
        this.guardRedis = guardRedis;
        this.mainRedis = mainRedis;
        this.meterRegistry = meterRegistry;
        this.redisAlerter = redisAlerter;
    }

    /** 先走 guard Redis，失败回退主 Redis，再失败返回 fallback。 */
    public <T> T onGuard(Function<StringRedisTemplate, T> action, T fallback) {
        try {
            return action.apply(guardRedis);
        } catch (Exception e) {
            log.warn("[AbuseGuard] guard Redis 操作失败，回退主 Redis：{}", e.getMessage());
        }
        try {
            return action.apply(mainRedis);
        } catch (Exception e) {
            log.error("[AbuseGuard] 主 Redis 也不可用，按降级策略处理：{}", e.getMessage());
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
        return fallback;
    }

    /**
     * 执行令牌桶脚本：guard Redis → 主 Redis；两边都失败返回 null，
     * 由调用方决定本机兜底策略。
     */
    public Long tryAcquireTokenBucket(String key, int limit) {
        Long allowed = executeTokenBucket(guardRedis, key, limit);
        if (allowed != null) {
            return allowed;
        }
        allowed = executeTokenBucket(mainRedis, key, limit);
        if (allowed == null) {
            redisAlerter.alert(ALERT_COMPONENT, "令牌桶执行失败（guard 与主 Redis 均不可用）key=" + key);
        }
        return allowed;
    }

    private Long executeTokenBucket(StringRedisTemplate template, String key, int limit) {
        try {
            return template.execute(
                    TOKEN_BUCKET_SCRIPT,
                    List.of(key),
                    String.valueOf(limit),
                    String.valueOf(limit / 60.0),
                    String.valueOf(System.currentTimeMillis() / 1000.0),
                    "120");
        } catch (Exception e) {
            log.warn("[AbuseGuard] 令牌桶执行失败 key={}：{}", key, e.getMessage());
            return null;
        }
    }

    public void setOnGuard(String key, String value, Duration ttl) {
        onGuard(r -> {
            if (ttl == null) {
                r.opsForValue().set(key, value);
            } else {
                r.opsForValue().set(key, value, ttl);
            }
            return Boolean.TRUE;
        }, Boolean.TRUE);
    }

    public void deleteOnGuard(String key) {
        onGuard(r -> r.delete(key), Boolean.FALSE);
    }

    public long readCounter(String key) {
        String value = onGuard(r -> r.opsForValue().get(key), null);
        Long parsed = parseLong(value, null);
        return parsed == null ? 0L : parsed;
    }

    public long incrementAndExpire(String key, long delta) {
        Long value = onGuard(r -> r.opsForValue().increment(key, delta), null);
        if (value == null) {
            return 0L;
        }
        if (value == delta) {
            onGuard(r -> {
                r.expire(key, COUNTER_TTL);
                return Boolean.TRUE;
            }, Boolean.TRUE);
        }
        return value;
    }

    public boolean putIfAbsent(String key, Duration ttl) {
        Boolean first = onGuard(r -> r.opsForValue().setIfAbsent(key, "1", ttl), null);
        return Boolean.TRUE.equals(first);
    }

    public void reject(String scene, String reason) {
        meterRegistry.counter("mindforge.ai.guard.rejected",
                "scene", normalizeScene(scene),
                "reason", reason).increment();
    }

    public static String normalizeScene(String scene) {
        return scene == null ? "UNKNOWN" : scene.toUpperCase(Locale.ROOT);
    }

    public static Long parseLong(String value, Long fallback) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}