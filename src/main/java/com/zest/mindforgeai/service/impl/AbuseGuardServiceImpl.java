package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.properties.AiGuardProperties;
import com.zest.mindforgeai.common.properties.GuardRedisProperties;
import com.zest.mindforgeai.pojo.vo.AiGuardStatusVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import com.zest.mindforgeai.service.support.guard.AiKillSwitch;
import com.zest.mindforgeai.service.support.guard.AiQuotaGuard;
import com.zest.mindforgeai.service.support.guard.GuardRedisSupport;
import com.zest.mindforgeai.service.support.guard.IpAbuseGuard;
import com.zest.mindforgeai.service.support.guard.StreamSlotGuard;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;

/**
 * AI 成本与滥用防护门面。
 * <p>
 * 具体策略按职责拆在 {@code service.support.guard} 下：
 * AI 配额/预算（{@link AiQuotaGuard}）、IP 注册验证码限流与邮箱黑名单
 * （{@link IpAbuseGuard}）、流式并发槽（{@link StreamSlotGuard}）、
 * 紧急停用开关（{@link AiKillSwitch}）、Redis 降级访问（{@link GuardRedisSupport}）。
 */
@Service
public class AbuseGuardServiceImpl implements AbuseGuardService {

    private final AiQuotaGuard aiQuotaGuard;
    private final IpAbuseGuard ipAbuseGuard;
    private final StreamSlotGuard streamSlotGuard;
    private final AiKillSwitch killSwitch;
    private final GuardRedisSupport redisSupport;
    private final AiGuardProperties properties;
    private final GuardRedisProperties guardRedisProperties;

    public AbuseGuardServiceImpl(AiQuotaGuard aiQuotaGuard,
                                 IpAbuseGuard ipAbuseGuard,
                                 StreamSlotGuard streamSlotGuard,
                                 AiKillSwitch killSwitch,
                                 GuardRedisSupport redisSupport,
                                 AiGuardProperties properties,
                                 GuardRedisProperties guardRedisProperties) {
        this.aiQuotaGuard = aiQuotaGuard;
        this.ipAbuseGuard = ipAbuseGuard;
        this.streamSlotGuard = streamSlotGuard;
        this.killSwitch = killSwitch;
        this.redisSupport = redisSupport;
        this.properties = properties;
        this.guardRedisProperties = guardRedisProperties;
    }

    @Override
    public void assertAiAllowed(String scene, Long userId) {
        aiQuotaGuard.assertAllowed(scene, userId);
    }

    @Override
    public void recordTokens(Long userId, String scene, long totalTokens) {
        aiQuotaGuard.recordTokens(userId, scene, totalTokens);
    }

    @Override
    public boolean tryAcquireStreamSlot(Long userId) {
        return streamSlotGuard.tryAcquireStreamSlot(userId);
    }

    @Override
    public void releaseStreamSlot(Long userId) {
        streamSlotGuard.releaseStreamSlot(userId);
    }

    @Override
    public void checkRegistrationIp(String ip) {
        ipAbuseGuard.checkRegistrationIp(ip);
    }

    @Override
    public void checkVerificationIp(String ip) {
        ipAbuseGuard.checkVerificationIp(ip);
    }

    @Override
    public void assertEmailDomainAllowed(String email) {
        ipAbuseGuard.assertEmailDomainAllowed(email);
    }

    @Override
    public boolean isKillSwitchOn() {
        return killSwitch.isOn();
    }

    @Override
    public void setKillSwitch(boolean enabled, String reason) {
        killSwitch.set(enabled, reason);
    }

    @Override
    public AiGuardStatusVO status() {
        return new AiGuardStatusVO()
                .setEnabled(properties.isEnabled())
                .setKillSwitch(killSwitch.isOn())
                .setKillSwitchReason(killSwitch.reason())
                .setGlobalTokensUsed(aiQuotaGuard.globalTokensUsed())
                .setGlobalTokenBudget(properties.getGlobalDailyTokenBudget())
                .setGlobalCallsUsed(aiQuotaGuard.globalCallsUsed())
                .setGlobalCallBudget(properties.getGlobalDailyCallBudget())
                .setPerUserTokenBudget(properties.getPerUserDailyTokenBudget())
                .setGuardRedisMode(StringUtils.hasText(guardRedisProperties.getHost())
                        ? "DEDICATED" : "MAIN_FALLBACK")
                .setDay(LocalDate.now().toString());
    }

    @Override
    public boolean markBudgetAlertOnce(String level) {
        String key = "mf:guard:alert:" + LocalDate.now() + ":" + level;
        return redisSupport.putIfAbsent(key, Duration.ofDays(1));
    }

    @Override
    public boolean shouldPauseBackgroundAi() {
        return aiQuotaGuard.shouldPauseBackground();
    }

    @Override
    public int getAsyncMaxPerUser() {
        return properties.getAsyncMaxPerUser();
    }

    @Override
    public int getAppStatusCacheSeconds() {
        return properties.getAppStatusCacheSeconds();
    }
}