package com.zest.mindforgeai.service.support.guard;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.AiGuardProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.Locale;

/** 注册/验证码的 IP 日限与邮箱域名黑名单。 */
@Component
public class IpAbuseGuard {

    private final GuardRedisSupport redisSupport;
    private final AiGuardProperties properties;

    public IpAbuseGuard(GuardRedisSupport redisSupport, AiGuardProperties properties) {
        this.redisSupport = redisSupport;
        this.properties = properties;
    }

    public void checkRegistrationIp(String ip) {
        if (!properties.isEnabled()) {
            return;
        }
        checkDailyIpCap("reg", ip, properties.getRegistrationDailyPerIp(), "注册");
    }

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
                redisSupport.reject("REGISTER", "blocked_email_domain");
                throw new BizException(ErrorCode.PARAM_INVALID, "该邮箱域名暂不支持注册");
            }
        }
    }

    private void checkDailyIpCap(String type, String ip, int limit, String label) {
        if (limit <= 0 || !StringUtils.hasText(ip)) {
            return;
        }
        String key = "mf:guard:ip:" + type + ":" + ip.trim() + ":" + LocalDate.now();
        long count = redisSupport.incrementAndExpire(key, 1L);
        if (count > limit) {
            redisSupport.reject("IP_" + type.toUpperCase(Locale.ROOT), "ip_daily_cap");
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                    label + "请求过于频繁，请明天再试");
        }
    }
}