package com.zest.mindforgeai.service.support.guard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.context.TraceIdHolder;
import com.zest.mindforgeai.service.AlertService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Redis 不可用告警：写 sys_alert（走现有 webhook 通知），同组件 5 分钟内只发一次。
 * <p>
 * 不使用 Redis 做去重 —— 告警触发的前提就是 Redis 已经挂了，去重只能放本机内存。
 */
@Slf4j
@Component
public class RedisUnavailableAlerter {

    private static final long COOLDOWN_MS = Duration.ofMinutes(5).toMillis();
    private static final int MAX_ERROR_LEN = 400;

    private final AlertService alertService;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, AtomicLong> lastAlertAt = new ConcurrentHashMap<>();

    public RedisUnavailableAlerter(AlertService alertService, ObjectMapper objectMapper) {
        this.alertService = alertService;
        this.objectMapper = objectMapper;
    }

    public void alert(String component, Throwable error) {
        String message = error == null
                ? "Redis 操作失败"
                : error.getClass().getSimpleName() + ": " + error.getMessage();
        alert(component, message);
    }

    public void alert(String component, String message) {
        try {
            long now = System.currentTimeMillis();
            AtomicLong last = lastAlertAt.computeIfAbsent(component, ignored -> new AtomicLong(0));
            long previous = last.get();
            if (now - previous < COOLDOWN_MS || !last.compareAndSet(previous, now)) {
                return;
            }

            String detail = objectMapper.writeValueAsString(Map.of(
                    "component", component,
                    "error", truncate(message),
                    "hint", "Redis 不可用，相关限流/登录防爆破暂降级为放行，请尽快恢复 Redis"));
            alertService.createFromAudit(null, "REDIS_UNAVAILABLE", "INFRA", component,
                    TraceIdHolder.get(), false, detail);
        } catch (Exception e) {
            // 告警本身失败不能影响业务
            log.warn("[RedisAlert] 发送 Redis 故障告警失败：{}", e.getMessage());
        }
    }

    private String truncate(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= MAX_ERROR_LEN
                ? message
                : message.substring(0, MAX_ERROR_LEN);
    }
}