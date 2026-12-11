package com.zest.mindforgeai.common.lock;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;

/**
 * 基于 Redis 的轻量级分布式排他锁模板。
 * <p>
 * 专为集群环境下的定时调度任务（@Scheduled）与异步清理任务设计，
 * 避免多 Pod / 容器节点在同一时刻重复执行清理 SQL 造成的锁竞争与资源浪费。
 *
 * @author crx
 * @since 2026-11-21
 */
@Slf4j
@Component
public class DistributedLockTemplate {

    private static final String UNLOCK_LUA =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> unlockScript;

    public DistributedLockTemplate(@Qualifier("guardStringRedisTemplate") StringRedisTemplate redis) {
        this.redis = redis;
        this.unlockScript = new DefaultRedisScript<>(UNLOCK_LUA, Long.class);
    }

    /**
     * 在分布式排他锁保护下执行逻辑。
     * 若未能抢占到锁（已被其他集群节点持有），则安全跳过本次执行。
     *
     * @param lockKey  锁的唯一键（例如 "mf:lock:task:async-cleanup"）
     * @param ttl      锁的租期（超时自动释放防死锁）
     * @param runnable 要执行的业务逻辑
     * @return true 表示成功获取锁并执行，false 表示未抢到锁已跳过
     */
    public boolean executeWithLock(String lockKey, Duration ttl, Runnable runnable) {
        String lockValue = UUID.randomUUID().toString();
        boolean acquired = false;
        try {
            Boolean result = redis.opsForValue().setIfAbsent(lockKey, lockValue, ttl);
            acquired = Boolean.TRUE.equals(result);
        } catch (Exception e) {
            log.warn("[DistributedLock] 获取锁异常 key={}，降级本地执行：{}", lockKey, e.getMessage());
            // Redis 临时故障降级执行，防止定时清理任务因缓存异常彻底停摆
            runnable.run();
            return true;
        }

        if (!acquired) {
            log.debug("[DistributedLock] 未获取到锁（其他节点正在执行），跳过本次任务 key={}", lockKey);
            return false;
        }

        try {
            runnable.run();
            return true;
        } finally {
            releaseLock(lockKey, lockValue);
        }
    }

    private void releaseLock(String lockKey, String lockValue) {
        try {
            redis.execute(unlockScript, Collections.singletonList(lockKey), lockValue);
        } catch (Exception e) {
            log.warn("[DistributedLock] 释放锁异常 key={}：{}", lockKey, e.getMessage());
        }
    }
}
