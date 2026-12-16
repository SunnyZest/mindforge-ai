package com.zest.mindforgeai.service.support.interview;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同一场面试的进程内防重入：generate / finish 并发触发时只放行一个。
 * 多实例部署时需要换成 Redis 锁或 SETNX。
 */
@Component
public class InterviewConcurrencyGuard {

    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    public boolean tryAcquire(Long interviewId) {
        return inFlight.add(interviewId);
    }

    public void release(Long interviewId) {
        inFlight.remove(interviewId);
    }
}