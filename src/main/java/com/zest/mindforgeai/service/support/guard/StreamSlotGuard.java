package com.zest.mindforgeai.service.support.guard;

import com.zest.mindforgeai.common.properties.AiGuardProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** 流式对话并发槽位：Redis INCR+TTL 共享计数，Redis 不可用时退回本机计数。 */
@Component
public class StreamSlotGuard {

    private static final Duration STREAM_SLOT_TTL = Duration.ofSeconds(200);

    private final GuardRedisSupport redisSupport;
    private final AiGuardProperties properties;

    /** guard Redis 完全不可用时的单机兜底（多实例部署时只保护本实例） */
    private final ConcurrentHashMap<Long, AtomicInteger> localStreamSlots = new ConcurrentHashMap<>();

    public StreamSlotGuard(GuardRedisSupport redisSupport, AiGuardProperties properties) {
        this.redisSupport = redisSupport;
        this.properties = properties;
    }

    public boolean tryAcquireStreamSlot(Long userId) {
        if (!properties.isEnabled() || userId == null) {
            return true;
        }
        int max = properties.getStreamMaxPerUser();
        if (max <= 0) {
            return true;
        }

        String key = streamSlotKey(userId);
        Long count = redisSupport.onGuard(r -> r.opsForValue().increment(key), null);
        if (count == null) {
            return localAcquire(userId, max);
        }
        if (count == 1L) {
            redisSupport.onGuard(r -> {
                r.expire(key, STREAM_SLOT_TTL);
                return Boolean.TRUE;
            }, Boolean.TRUE);
        }
        if (count > max) {
            redisSupport.onGuard(r -> r.opsForValue().decrement(key), null);
            return false;
        }
        return true;
    }

    /** 释放流式对话并发槽位；重复释放会兜底归零。 */
    public void releaseStreamSlot(Long userId) {
        if (userId == null) {
            return;
        }
        String key = streamSlotKey(userId);
        Long remaining = redisSupport.onGuard(r -> r.opsForValue().decrement(key), null);
        if (remaining != null && remaining < 0) {
            redisSupport.onGuard(r -> {
                r.opsForValue().set(key, "0", Duration.ofMinutes(1));
                return Boolean.TRUE;
            }, Boolean.TRUE);
        }
        localRelease(userId);
    }

    private String streamSlotKey(Long userId) {
        return "mf:guard:stream:" + userId;
    }

    private boolean localAcquire(Long userId, int max) {
        AtomicInteger counter = localStreamSlots.computeIfAbsent(userId, k -> new AtomicInteger());
        if (counter.incrementAndGet() > max) {
            counter.decrementAndGet();
            return false;
        }
        return true;
    }

    private void localRelease(Long userId) {
        localStreamSlots.computeIfPresent(userId, (key, counter) ->
                counter.decrementAndGet() <= 0 ? null : counter);
    }
}