package com.zest.mindforgeai.service.support.guard;

import com.zest.mindforgeai.common.properties.AiGuardProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** AI 紧急停用开关：管理端动态键 + 配置静态兜底。 */
@Slf4j
@Component
public class AiKillSwitch {

    private static final String KILL_SWITCH_KEY = "mf:guard:killswitch";
    private static final String KILL_SWITCH_REASON_KEY = "mf:guard:killswitch:reason";

    private final GuardRedisSupport redisSupport;
    private final AiGuardProperties properties;

    public AiKillSwitch(GuardRedisSupport redisSupport, AiGuardProperties properties) {
        this.redisSupport = redisSupport;
        this.properties = properties;
    }

    public boolean isOn() {
        if (properties.isKillSwitch()) {
            return true;
        }
        String value = redisSupport.onGuard(r -> r.opsForValue().get(KILL_SWITCH_KEY), null);
        return "1".equals(value);
    }

    public void set(boolean enabled, String reason) {
        if (enabled) {
            redisSupport.setOnGuard(KILL_SWITCH_KEY, "1", null);
            redisSupport.setOnGuard(KILL_SWITCH_REASON_KEY, reason == null ? "" : reason, null);
            log.warn("[AbuseGuard] 管理端打开 AI 紧急停用开关 reason={}", reason);
        } else {
            redisSupport.deleteOnGuard(KILL_SWITCH_KEY);
            redisSupport.deleteOnGuard(KILL_SWITCH_REASON_KEY);
            log.warn("[AbuseGuard] 管理端关闭 AI 紧急停用开关");
        }
    }

    public String reason() {
        return redisSupport.onGuard(r -> r.opsForValue().get(KILL_SWITCH_REASON_KEY), null);
    }
}