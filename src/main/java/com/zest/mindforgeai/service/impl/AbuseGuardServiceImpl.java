package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.AiGuardProperties;
import com.zest.mindforgeai.common.properties.GuardRedisProperties;
import com.zest.mindforgeai.pojo.entity.User;
import com.zest.mindforgeai.pojo.vo.AiGuardStatusVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import com.zest.mindforgeai.service.UserService;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * AI 成本与滥用防护闸门。
 * <p>
 * 它解决的是一组「单点配额挡不住」的问题：
 * <ul>
 *   <li>只有每日次数上限 → 攻击者可以在几分钟内打满一天额度，正常用户被挤掉；</li>
 *   <li>只有按 IP 限流 → 代理池直接绕过；</li>
 *   <li>只有单用户配额 → 批量注册账号即可放大；</li>
 *   <li>没有全局预算/开关 → 发现刷量时无法立刻止损。</li>
 * </ul>
 * 这里叠加：按用户+场景的分钟级令牌桶、单用户/全站 token 预算、
 * 全站调用预算、紧急开关、并发槽位、注册/验证码 IP 日限、新账号冷却。
 * <p>
 * 安全计数器走 {@code guardStringRedisTemplate}（独立实例优先），
 * 避免主 Redis 的 allkeys-lru 在内存压力下把配额键淘汰掉。
 *
 * @author crx
 * @since 2026-12-10
 */
@Slf4j
@Service
public class AbuseGuardServiceImpl implements AbuseGuardService {

    private static final String KILL_SWITCH_KEY = "mf:guard:killswitch";
    private static final String KILL_SWITCH_REASON_KEY = "mf:guard:killswitch:reason";
    private static final Duration COUNTER_TTL = Duration.ofDays(2);
    private static final Duration STREAM_SLOT_TTL = Duration.ofSeconds(200);
    private static final Duration USER_CREATED_CACHE_TTL = Duration.ofHours(1);

    /**
     * 按用户+场景的令牌桶。与 RateLimitFilter 的脚本一致：
     * 读令牌 → 按流逝时间回填 → 判断 → 扣减 → 写回，必须原子执行。
     */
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

    private final StringRedisTemplate guardRedis;
    private final StringRedisTemplate mainRedis;
    private final AiGuardProperties properties;
    private final GuardRedisProperties guardRedisProperties;
    private final UserService userService;
    private final MeterRegistry meterRegistry;

    /** guard Redis 完全不可用时的单机兜底（多实例部署时只保护本实例） */
    private final ConcurrentHashMap<Long, AtomicInteger> localStreamSlots = new ConcurrentHashMap<>();

    /**
     * 两个 Redis 都不可用时的本机分钟窗口兜底。
     * <p>
     * 只保护「突发爆破」这一层：Redis 故障期间仍按 userId + scene 限制每分钟调用量，
     * 避免 fail-open 变成完全裸奔。多实例下每个实例各算一份，属于可用性优先的降级。
     */
    private final ConcurrentHashMap<String, LocalMinuteWindow> localMinuteWindows = new ConcurrentHashMap<>();

    public AbuseGuardServiceImpl(@Qualifier("guardStringRedisTemplate") StringRedisTemplate guardRedis,
                             StringRedisTemplate mainRedis,
                             AiGuardProperties properties,
                             GuardRedisProperties guardRedisProperties,
                             UserService userService,
                             MeterRegistry meterRegistry) {
        this.guardRedis = guardRedis;
        this.mainRedis = mainRedis;
        this.properties = properties;
        this.guardRedisProperties = guardRedisProperties;
        this.userService = userService;
        this.meterRegistry = meterRegistry;
    }

    /**
     * 每次真正发起 AI 调用前执行。
     * <p>
     * 顺序有讲究：kill switch 最先（止损），再新账号冷却（批量注册），
     * 再分钟级限速（突发），最后 token/调用预算（总量）。
     *
     * @param scene  AI 配额场景，如 CHAT / RESUME_PARSE
     * @param userId 触发用户；系统调用可为空
     * @throws BizException 被拦截时抛出 42901 / 50302
     */
    public void assertAiAllowed(String scene, Long userId) {
        if (isKillSwitchOn()) {
            reject(scene, "kill_switch");
            throw new BizException(ErrorCode.AI_GUARD_DISABLED);
        }
        if (!properties.isEnabled()) {
            return;
        }

        if (userId != null) {
            assertNewAccountAllowed(userId);
            if (!tryAcquirePerMinute(scene, userId)) {
                reject(scene, "per_minute");
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "操作过于频繁，请稍后再试");
            }
            long userTokens = readCounter(userTokenKey(userId));
            if (properties.getPerUserDailyTokenBudget() > 0
                    && userTokens >= properties.getPerUserDailyTokenBudget()) {
                reject(scene, "user_token_budget");
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "今日 AI token 额度已用完，请明天再试");
            }
        }

        long globalTokens = readCounter(globalTokenKey());
        if (properties.getGlobalDailyTokenBudget() > 0
                && globalTokens >= properties.getGlobalDailyTokenBudget()) {
            reject(scene, "global_token_budget");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "AI 服务今日总预算已用完，请明天再试");
        }

        long globalCalls = incrementAndExpire(globalCallKey(), 1L);
        if (properties.getGlobalDailyCallBudget() > 0
                && globalCalls > properties.getGlobalDailyCallBudget()) {
            reject(scene, "global_call_budget");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "AI 服务今日总调用量已达上限，请明天再试");
        }
    }

    /**
     * Python 上报 token 用量后累计到预算计数器。
     * <p>
     * 这是「事后记账」：调用前只能看到上一次累计值，所以允许少量超支；
     * 真正兜底的是单次输入长度限制 + 分钟级限速。
     */
    public void recordTokens(Long userId, String scene, long totalTokens) {
        if (!properties.isEnabled() || totalTokens <= 0) {
            return;
        }
        if (StringUtils.hasText(scene)) {
            meterRegistry.counter("mindforge.ai.tokens",
                    "scene", scene.toUpperCase(Locale.ROOT)).increment(totalTokens);
        }
        if (userId != null) {
            incrementAndExpire(userTokenKey(userId), totalTokens);
        }
        incrementAndExpire(globalTokenKey(), totalTokens);
    }

    /**
     * 获取一个流式对话并发槽位。
     * <p>
     * 用 Redis INCR + TTL 而不是本地信号量：TTL 兜住进程崩溃，
     * 多实例也能共享同一份计数。Redis 完全不可用时才退回本机计数。
     */
    public boolean tryAcquireStreamSlot(Long userId) {
        if (!properties.isEnabled() || userId == null) {
            return true;
        }
        int max = properties.getStreamMaxPerUser();
        if (max <= 0) {
            return true;
        }

        String key = streamSlotKey(userId);
        Long count = onGuard(r -> r.opsForValue().increment(key), null);
        if (count == null) {
            return localAcquire(userId, max);
        }
        if (count == 1L) {
            onGuard(r -> {
                r.expire(key, STREAM_SLOT_TTL);
                return Boolean.TRUE;
            }, Boolean.TRUE);
        }
        if (count > max) {
            onGuard(r -> r.opsForValue().decrement(key), null);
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
        Long remaining = onGuard(r -> r.opsForValue().decrement(key), null);
        if (remaining != null && remaining < 0) {
            onGuard(r -> {
                r.opsForValue().set(key, "0", Duration.ofMinutes(1));
                return Boolean.TRUE;
            }, Boolean.TRUE);
        }
        localRelease(userId);
    }

    /** 同一 IP 每日注册次数上限。 */
    public void checkRegistrationIp(String ip) {
        if (!properties.isEnabled()) {
            return;
        }
        checkDailyIpCap("reg", ip, properties.getRegistrationDailyPerIp(), "注册");
    }

    /** 同一 IP 每日发送验证码次数上限。 */
    public void checkVerificationIp(String ip) {
        if (!properties.isEnabled()) {
            return;
        }
        checkDailyIpCap("code", ip, properties.getVerificationDailyPerIp(), "验证码");
    }

    /** 邮箱域名黑名单（精确域名或后缀）。 */
    public void assertEmailDomainAllowed(String email) {
        if (!StringUtils.hasText(email)
                || properties.getBlockedEmailDomains() == null
                || properties.getBlockedEmailDomains().isEmpty()) {
            return;
        }
        int at = email.lastIndexOf('@');
        if (at < 0 || at == email.length() - 1) {
            return;
        }
        String domain = email.substring(at + 1).toLowerCase(Locale.ROOT);
        for (String blocked : properties.getBlockedEmailDomains()) {
            if (!StringUtils.hasText(blocked)) {
                continue;
            }
            String rule = blocked.trim().toLowerCase(Locale.ROOT);
            if (domain.equals(rule) || domain.endsWith("." + rule)) {
                reject("REGISTER", "blocked_email_domain");
                throw new BizException(ErrorCode.PARAM_INVALID, "该邮箱域名暂不支持注册");
            }
        }
    }

    /** 紧急停用开关（管理端动态键 + 配置静态兜底）。 */
    public boolean isKillSwitchOn() {
        if (properties.isKillSwitch()) {
            return true;
        }
        String value = onGuard(r -> r.opsForValue().get(KILL_SWITCH_KEY), null);
        return "1".equals(value);
    }

    public void setKillSwitch(boolean enabled, String reason) {
        if (enabled) {
            setOnGuard(KILL_SWITCH_KEY, "1", null);
            setOnGuard(KILL_SWITCH_REASON_KEY, reason == null ? "" : reason, null);
            log.warn("[AbuseGuard] 管理端打开 AI 紧急停用开关 reason={}", reason);
        } else {
            deleteOnGuard(KILL_SWITCH_KEY);
            deleteOnGuard(KILL_SWITCH_REASON_KEY);
            log.warn("[AbuseGuard] 管理端关闭 AI 紧急停用开关");
        }
    }

    public AiGuardStatusVO status() {
        return new AiGuardStatusVO()
                .setEnabled(properties.isEnabled())
                .setKillSwitch(isKillSwitchOn())
                .setKillSwitchReason(onGuard(r -> r.opsForValue().get(KILL_SWITCH_REASON_KEY), null))
                .setGlobalTokensUsed(readCounter(globalTokenKey()))
                .setGlobalTokenBudget(properties.getGlobalDailyTokenBudget())
                .setGlobalCallsUsed(readCounter(globalCallKey()))
                .setGlobalCallBudget(properties.getGlobalDailyCallBudget())
                .setPerUserTokenBudget(properties.getPerUserDailyTokenBudget())
                .setGuardRedisMode(StringUtils.hasText(guardRedisProperties.getHost())
                        ? "DEDICATED" : "MAIN_FALLBACK")
                .setDay(LocalDate.now().toString());
    }

    /** 预算阈值告警去重：同一天同一档位只返回一次 true。 */
    public boolean markBudgetAlertOnce(String level) {
        String key = "mf:guard:alert:" + LocalDate.now() + ":" + level;
        Boolean first = onGuard(
                r -> r.opsForValue().setIfAbsent(key, "1", Duration.ofDays(1)),
                null);
        return Boolean.TRUE.equals(first);
    }

    /**
     * 后台流水线（Python poller 认领文档）是否应暂停。
     * <p>
     * 后台解析/向量化不经过用户级 {@code AiQuotaService}，所以 kill switch
     * 和全局预算必须在这里单独兜一层，否则「停用 AI」之后 Python 仍会继续烧 embedding。
     * 用户级预算不参与：某个人额度用完不该影响全站文档处理。
     */
    public boolean shouldPauseBackgroundAi() {
        if (isKillSwitchOn()) {
            return true;
        }
        if (!properties.isEnabled()) {
            return false;
        }
        long globalTokens = readCounter(globalTokenKey());
        return properties.getGlobalDailyTokenBudget() > 0
                && globalTokens >= properties.getGlobalDailyTokenBudget();
    }

    public int getAsyncMaxPerUser() {
        return properties.getAsyncMaxPerUser();
    }

    public int getAppStatusCacheSeconds() {
        return properties.getAppStatusCacheSeconds();
    }

    /* ---------- 内部 ---------- */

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
            reject("NEW_ACCOUNT", "new_account");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    "新账号需注册满 " + cooldownMinutes + " 分钟后才能使用 AI 功能");
        }
    }

    private Long readUserCreatedAt(Long userId) {
        String key = "mf:guard:user:created:" + userId;
        String cached = onGuard(r -> r.opsForValue().get(key), null);
        Long parsed = parseLong(cached, null);
        if (parsed != null) {
            return parsed;
        }
        User user = userService.getById(userId);
        if (user == null || user.getCreatedAt() == null) {
            return null;
        }
        long epoch = user.getCreatedAt().atZone(ZoneId.systemDefault()).toEpochSecond();
        setOnGuard(key, String.valueOf(epoch), USER_CREATED_CACHE_TTL);
        return epoch;
    }

    private boolean tryAcquirePerMinute(String scene, Long userId) {
        int limit = resolvePerMinuteLimit(scene);
        if (limit <= 0) {
            return true;
        }
        String key = "mf:guard:pm:" + userId + ":" + normalizeScene(scene);
        Long allowed = executeTokenBucket(guardRedis, key, limit);
        if (allowed != null) {
            return allowed == 1L;
        }
        // guard Redis 不可用，退到主 Redis
        allowed = executeTokenBucket(mainRedis, key, limit);
        if (allowed != null) {
            return allowed == 1L;
        }
        // 两边都不可用：退回本机分钟窗口，而不是完全放行。
        // 这样 Redis 故障期间仍能挡住「高频爆破 API Key」，只是多实例各算一份。
        long currentMinute = System.currentTimeMillis() / 60_000L;
        boolean allowedLocally = localMinuteWindows.computeIfAbsent(
                        userId + ":" + normalizeScene(scene),
                        ignored -> new LocalMinuteWindow(currentMinute))
                .tryAcquire(currentMinute, limit);
        if (allowedLocally) {
            log.warn("[AbuseGuard] 限流 Redis 不可用，使用本机兜底 userId={} scene={}", userId, scene);
        } else {
            log.error("[AbuseGuard] Redis 不可用且本机兜底限流拒绝 userId={} scene={}", userId, scene);
        }
        return allowedLocally;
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

    private int resolvePerMinuteLimit(String scene) {
        if (properties.getPerMinuteLimits() == null) {
            return properties.getDefaultPerMinuteLimit();
        }
        Integer configured = properties.getPerMinuteLimits().get(normalizeScene(scene));
        if (configured == null) {
            // 配置绑定对 map key 大小写没有强保证，这里兜一层小写查找
            configured = properties.getPerMinuteLimits().get(normalizeScene(scene).toLowerCase(Locale.ROOT));
        }
        if (configured == null) {
            configured = properties.getDefaultPerMinuteLimit();
        }
        return configured == null ? 0 : configured;
    }

    private void checkDailyIpCap(String type, String ip, int limit, String label) {
        if (limit <= 0 || !StringUtils.hasText(ip)) {
            return;
        }
        String key = "mf:guard:ip:" + type + ":" + ip.trim() + ":" + LocalDate.now();
        long count = incrementAndExpire(key, 1L);
        if (count > limit) {
            reject("IP_" + type.toUpperCase(Locale.ROOT), "ip_daily_cap");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    label + "请求过于频繁，请明天再试");
        }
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

    private String streamSlotKey(Long userId) {
        return "mf:guard:stream:" + userId;
    }

    private long readCounter(String key) {
        String value = onGuard(r -> r.opsForValue().get(key), null);
        Long parsed = parseLong(value, null);
        return parsed == null ? 0L : parsed;
    }

    private long incrementAndExpire(String key, long delta) {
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

    private void setOnGuard(String key, String value, Duration ttl) {
        onGuard(r -> {
            if (ttl == null) {
                r.opsForValue().set(key, value);
            } else {
                r.opsForValue().set(key, value, ttl);
            }
            return Boolean.TRUE;
        }, Boolean.TRUE);
    }

    private void deleteOnGuard(String key) {
        onGuard(r -> r.delete(key), Boolean.FALSE);
    }

    private <T> T onGuard(Function<StringRedisTemplate, T> action, T fallback) {
        try {
            return action.apply(guardRedis);
        } catch (Exception e) {
            log.warn("[AbuseGuard] guard Redis 操作失败，回退主 Redis：{}", e.getMessage());
        }
        try {
            return action.apply(mainRedis);
        } catch (Exception e) {
            log.error("[AbuseGuard] 主 Redis 也不可用，按降级策略处理：{}", e.getMessage());
        }
        return fallback;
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

    private String normalizeScene(String scene) {
        return scene == null ? "UNKNOWN" : scene.toUpperCase(Locale.ROOT);
    }

    private Long parseLong(String value, Long fallback) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void reject(String scene, String reason) {
        meterRegistry.counter("mindforge.ai.guard.rejected",
                "scene", normalizeScene(scene),
                "reason", reason).increment();
    }
}