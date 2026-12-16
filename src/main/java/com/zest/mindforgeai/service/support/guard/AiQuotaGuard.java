package com.zest.mindforgeai.service.support.guard;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.AiGuardProperties;
import com.zest.mindforgeai.pojo.entity.User;
import com.zest.mindforgeai.service.UserService;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 调用前的配额闸门：kill switch → 新账号冷却 → 分钟级令牌桶
 * → 单用户/全站 token 预算 → 全站调用预算。
 */
@Slf4j
@Component
public class AiQuotaGuard {

    private static final Duration USER_CREATED_CACHE_TTL = Duration.ofHours(1);

    private final GuardRedisSupport redisSupport;
    private final AiGuardProperties properties;
    private final UserService userService;
    private final AiKillSwitch killSwitch;
    private final MeterRegistry meterRegistry;

    /** 两个 Redis 都不可用时的本机分钟窗口兜底（多实例各算一份）。 */
    private final ConcurrentHashMap<String, LocalMinuteWindow> localMinuteWindows = new ConcurrentHashMap<>();

    public AiQuotaGuard(GuardRedisSupport redisSupport,
                        AiGuardProperties properties,
                        UserService userService,
                        AiKillSwitch killSwitch,
                        MeterRegistry meterRegistry) {
        this.redisSupport = redisSupport;
        this.properties = properties;
        this.userService = userService;
        this.killSwitch = killSwitch;
        this.meterRegistry = meterRegistry;
    }

    /**
     * 每次真正发起 AI 调用前执行。
     * 顺序：kill switch 最先（止损），再新账号冷却（批量注册），
     * 再分钟级限速（突发），最后 token/调用预算（总量）。
     */
    public void assertAllowed(String scene, Long userId) {
        if (killSwitch.isOn()) {
            redisSupport.reject(scene, "kill_switch");
            throw new BizException(ErrorCode.AI_GUARD_DISABLED);
        }
        if (!properties.isEnabled()) {
            return;
        }

        if (userId != null) {
            assertNewAccountAllowed(userId);
            if (!tryAcquirePerMinute(scene, userId)) {
                redisSupport.reject(scene, "per_minute");
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁，请稍后再试");
            }
            long userTokens = redisSupport.readCounter(userTokenKey(userId));
            if (properties.getPerUserDailyTokenBudget() > 0
                    && userTokens >= properties.getPerUserDailyTokenBudget()) {
                redisSupport.reject(scene, "user_token_budget");
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "今日 AI token 额度已用完，请明天再试");
            }
        }

        long globalTokens = redisSupport.readCounter(globalTokenKey());
        if (properties.getGlobalDailyTokenBudget() > 0
                && globalTokens >= properties.getGlobalDailyTokenBudget()) {
            redisSupport.reject(scene, "global_token_budget");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "AI 服务今日总预算已用完，请明天再试");
        }

        long globalCalls = redisSupport.incrementAndExpire(globalCallKey(), 1L);
        if (properties.getGlobalDailyCallBudget() > 0
                && globalCalls > properties.getGlobalDailyCallBudget()) {
            redisSupport.reject(scene, "global_call_budget");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "AI 服务今日总调用量已达上限，请明天再试");
        }
    }

    /** Python 上报 token 用量后累计到预算计数器（事后记账，允许少量超支）。 */
    public void recordTokens(Long userId, String scene, long totalTokens) {
        if (!properties.isEnabled() || totalTokens <= 0) {
            return;
        }
        if (StringUtils.hasText(scene)) {
            meterRegistry.counter("mindforge.ai.tokens",
                    "scene", scene.toUpperCase(Locale.ROOT)).increment(totalTokens);
        }
        if (userId != null) {
            redisSupport.incrementAndExpire(userTokenKey(userId), totalTokens);
        }
        redisSupport.incrementAndExpire(globalTokenKey(), totalTokens);
    }

    /**
     * 后台流水线（Python poller 认领文档）是否应暂停。
     * 后台解析/向量化不经过用户级配额，所以 kill switch 和全局预算单独兜一层。
     */
    public boolean shouldPauseBackground() {
        if (killSwitch.isOn()) {
            return true;
        }
        if (!properties.isEnabled()) {
            return false;
        }
        long globalTokens = redisSupport.readCounter(globalTokenKey());
        return properties.getGlobalDailyTokenBudget() > 0
                && globalTokens >= properties.getGlobalDailyTokenBudget();
    }

    public long globalTokensUsed() {
        return redisSupport.readCounter(globalTokenKey());
    }

    public long globalCallsUsed() {
        return redisSupport.readCounter(globalCallKey());
    }

    private void assertNewAccountAllowed(Long userId) {
        int cooldownMinutes = properties.getNewAccountCooldownMinutes();
        if (cooldownMinutes <= 0) {
            return;
        }
        Long createdAtEpoch = readUserCreatedAt(userId);
        if (createdAtEpoch == null) {
            return;
        }
        long cutoff = Instant.now().getEpochSecond() - cooldownMinutes * 60L;
        if (createdAtEpoch > cutoff) {
            redisSupport.reject("NEW_ACCOUNT", "new_account");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    "新账号需注册满 " + cooldownMinutes + " 分钟后才能使用 AI 功能");
        }
    }

    private Long readUserCreatedAt(Long userId) {
        String key = "mf:guard:user:created:" + userId;
        String cached = redisSupport.onGuard(r -> r.opsForValue().get(key), null);
        Long parsed = GuardRedisSupport.parseLong(cached, null);
        if (parsed != null) {
            return parsed;
        }
        User user = userService.getById(userId);
        if (user == null || user.getCreatedAt() == null) {
            return null;
        }
        long epoch = user.getCreatedAt().atZone(ZoneId.systemDefault()).toEpochSecond();
        redisSupport.setOnGuard(key, String.valueOf(epoch), USER_CREATED_CACHE_TTL);
        return epoch;
    }

    private boolean tryAcquirePerMinute(String scene, Long userId) {
        int limit = resolvePerMinuteLimit(scene);
        if (limit <= 0) {
            return true;
        }
        String key = "mf:guard:pm:" + userId + ":" + GuardRedisSupport.normalizeScene(scene);
        Long allowed = redisSupport.tryAcquireTokenBucket(key, limit);
        if (allowed != null) {
            return allowed == 1L;
        }
        // 两边都不可用：退回本机分钟窗口，避免 fail-open 变成完全裸奔
        long currentMinute = System.currentTimeMillis() / 60_000L;
        boolean allowedLocally = localMinuteWindows.computeIfAbsent(
                        userId + ":" + GuardRedisSupport.normalizeScene(scene),
                        ignored -> new LocalMinuteWindow(currentMinute))
                .tryAcquire(currentMinute, limit);
        if (allowedLocally) {
            log.warn("[AbuseGuard] 限流 Redis 不可用，使用本机兜底 userId={} scene={}", userId, scene);
        } else {
            log.error("[AbuseGuard] Redis 不可用且本机兜底限流拒绝 userId={} scene={}", userId, scene);
        }
        return allowedLocally;
    }

    private int resolvePerMinuteLimit(String scene) {
        String normalized = GuardRedisSupport.normalizeScene(scene);
        if (properties.getPerMinuteLimits() == null) {
            return properties.getDefaultPerMinuteLimit();
        }
        Integer configured = properties.getPerMinuteLimits().get(normalized);
        if (configured == null) {
            // 配置绑定对 map key 大小写没有强保证，这里兜一层小写查找
            configured = properties.getPerMinuteLimits().get(normalized.toLowerCase(Locale.ROOT));
        }
        if (configured == null) {
            configured = properties.getDefaultPerMinuteLimit();
        }
        return configured == null ? 0 : configured;
    }

    private String userTokenKey(Long userId) {
        return "mf:guard:tokens:user:" + userId + ":" + LocalDate.now();
    }

    private String globalTokenKey() {
        return "mf:guard:tokens:global:" + LocalDate.now();
    }

    private String globalCallKey() {
        return "mf:guard:calls:global:" + LocalDate.now();
    }

    private static final class LocalMinuteWindow {
        private long minute;
        private int count;

        private LocalMinuteWindow(long minute) {
            this.minute = minute;
        }

        private synchronized boolean tryAcquire(long currentMinute, int limit) {
            if (minute != currentMinute) {
                minute = currentMinute;
                count = 0;
            }
            if (count >= limit) {
                return false;
            }
            count++;
            return true;
        }
    }
}