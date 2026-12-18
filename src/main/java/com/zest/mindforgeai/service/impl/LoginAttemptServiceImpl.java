package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.SecurityProperties;
import com.zest.mindforgeai.service.LoginAttemptService;
import com.zest.mindforgeai.service.support.guard.RedisUnavailableAlerter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Locale;

/**
 * 登录失败限制实现 —— 用 Redis 计数。
 * <p>
 * <b>为什么不用单独的「锁定状态」字段：</b>
 * 失败次数本身就能表达锁定 —— 计数达到阈值即为锁定，
 * 而 key 的 TTL 到期后计数自动消失，也就自动解锁了。
 * 少维护一份状态，就少一处不一致的可能。
 *
 * @author crx
 * @since 2026-10-07
 */
@Slf4j
@Service
public class LoginAttemptServiceImpl implements LoginAttemptService {

    /** key 前缀，方便在 Redis 里辨认，也避免和其他业务冲突 */
    private static final String PREFIX_USER = "mf:login:fail:u:";
    private static final String PREFIX_IP = "mf:login:fail:ip:";
    private static final String PREFIX_PWD_USER = "mf:pwd:fail:u:";
    private static final String PREFIX_PWD_IP = "mf:pwd:fail:ip:";

    /** 用户名最大长度，对齐 {@code user.username varchar(32)} —— 也是 Redis key 长度的硬上限 */
    private static final int MAX_USERNAME_LEN = 32;

    private final SecurityProperties properties;
    private final StringRedisTemplate redis;
    private final RedisUnavailableAlerter redisAlerter;

    public LoginAttemptServiceImpl(SecurityProperties properties,
                                   @Qualifier("guardStringRedisTemplate") StringRedisTemplate redis,
                                   RedisUnavailableAlerter redisAlerter) {
        this.properties = properties;
        this.redis = redis;
        this.redisAlerter = redisAlerter;
    }

    private static final String ALERT_COMPONENT = "AUTH_GUARD";

    /**
     * <b>Redis 不可用时的降级：放行（fail-open）。</b>
     * <p>
     * 权衡过的选择：
     * <ul>
     *   <li>fail-closed（拒绝登录）→ Redis 一挂，<b>所有人都登不进来</b>，
     *       把一个「计数组件故障」放大成「全站不可用」</li>
     *   <li>fail-open（放行）→ 登录限制暂时失效，可能被爆破，
     *       但服务还是可用的，而且有 ERROR 日志能立刻发现</li>
     * </ul>
     * 可用性优先。代价是 Redis 故障期间防护变弱 ——
     * 所以这里必须打 ERROR，让运维尽快恢复 Redis。
     * <p>
     * ⚠️ 别把这里的 try-catch 去掉：实测踩过，
     * Redis 没起来时登录接口直接 500，而且错误信息是「系统内部异常」，
     * 排查时会往错误的方向找。
     */
    @Override
    public void checkNotLocked(String username, String clientIp) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return;
        }

        try {
            SecurityProperties.LoginAttempt cfg = properties.getLoginAttempt();
            long userRemain = lockedRemainSeconds(PREFIX_USER + normalize(username), cfg.getMaxPerUsername());
            long ipRemain = lockedRemainSeconds(PREFIX_IP + clientIp, cfg.getMaxPerIp());
            long remain = Math.max(userRemain, ipRemain);

            if (remain > 0) {
                long minutes = (remain + 59) / 60;      // 向上取整，别显示「0 分钟」
                log.warn("登录被拒：账号或 IP 处于锁定中，剩余 {} 分钟（username={} ip={}）",
                        minutes, username, clientIp);
                throw new BizException(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS,
                        String.format("登录失败次数过多，请 %d 分钟后再试", minutes));
            }
        } catch (BizException e) {
            throw e;                                    // 业务异常照常往上抛
        } catch (Exception e) {
            log.error("检查登录锁定状态失败（Redis 不可用？），本次放行 —— "
                    + "此时登录失败限制形同虚设，请尽快恢复 Redis", e);
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
    }

    @Override
    public void recordFailure(String username, String clientIp) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return;
        }

        try {
            SecurityProperties.LoginAttempt cfg = properties.getLoginAttempt();
            int userCount = increment(PREFIX_USER + normalize(username), cfg.getLockMinutes());
            int ipCount = increment(PREFIX_IP + clientIp, cfg.getLockMinutes());

            // 只在「刚好达到阈值」那一次打日志，避免每次失败都刷屏
            if (userCount == cfg.getMaxPerUsername()) {
                log.warn("账号 {} 连续登录失败 {} 次，已锁定 {} 分钟",
                        username, userCount, cfg.getLockMinutes());
            }
            if (ipCount == cfg.getMaxPerIp()) {
                log.warn("IP {} 连续登录失败 {} 次，已锁定 {} 分钟",
                        clientIp, ipCount, cfg.getLockMinutes());
            }
        } catch (Exception e) {
            // 计数失败不影响「本次登录失败」这个事实的返回，只记日志
            log.error("记录登录失败次数失败（Redis 不可用？）username={}", username, e);
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
    }

    @Override
    public void recordSuccess(String username, String clientIp) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return;
        }
        try {
            // 只清账号 —— IP 计数留着，防止「攻击者自己登录成功一次就把额度重置」
            redis.delete(PREFIX_USER + normalize(username));
        } catch (Exception e) {
            log.error("清除登录失败计数失败（Redis 不可用？）username={}", username, e);
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
    }

    @Override
    public void checkPasswordChangeNotLocked(String username, String clientIp) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return;
        }

        try {
            SecurityProperties.LoginAttempt cfg = properties.getLoginAttempt();
            long userRemain = lockedRemainSeconds(PREFIX_PWD_USER + normalize(username), cfg.getMaxPerUsername());
            long ipRemain = lockedRemainSeconds(PREFIX_PWD_IP + clientIp, cfg.getMaxPerIp());
            long remain = Math.max(userRemain, ipRemain);

            if (remain > 0) {
                long minutes = (remain + 59) / 60;
                log.warn("修改密码被拒：账号或 IP 处于锁定中，剩余 {} 分钟（username={} ip={}）",
                        minutes, username, clientIp);
                throw new BizException(ErrorCode.PASSWORD_CHANGE_TOO_MANY_ATTEMPTS,
                        String.format("修改密码失败次数过多，请 %d 分钟后再试", minutes));
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("检查修改密码锁定状态失败（Redis 不可用？），本次放行", e);
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
    }

    @Override
    public void recordPasswordChangeFailure(String username, String clientIp) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return;
        }

        try {
            SecurityProperties.LoginAttempt cfg = properties.getLoginAttempt();
            int userCount = increment(PREFIX_PWD_USER + normalize(username), cfg.getLockMinutes());
            int ipCount = increment(PREFIX_PWD_IP + clientIp, cfg.getLockMinutes());

            if (userCount == cfg.getMaxPerUsername()) {
                log.warn("账号 {} 连续修改密码失败 {} 次，已锁定 {} 分钟",
                        username, userCount, cfg.getLockMinutes());
            }
            if (ipCount == cfg.getMaxPerIp()) {
                log.warn("IP {} 连续修改密码失败 {} 次，已锁定 {} 分钟",
                        clientIp, ipCount, cfg.getLockMinutes());
            }
        } catch (Exception e) {
            log.error("记录修改密码失败次数失败（Redis 不可用？）username={}", username, e);
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
    }

    @Override
    public void recordPasswordChangeSuccess(String username, String clientIp) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return;
        }
        try {
            redis.delete(PREFIX_PWD_USER + normalize(username));
        } catch (Exception e) {
            log.error("清除修改密码失败计数失败（Redis 不可用？）username={}", username, e);
            redisAlerter.alert(ALERT_COMPONENT, e);
        }
    }

    // ---------- 只读查询（管理端排障用） ----------

    /**
     * ⚠️ 为什么不直接让管理端去 Redis 里按 {@code mf:login:fail:u:} + 用户名 自己取：
     * 那个 key 的拼法（含小写归一、截断）只该有一处实现。
     * 在调用方复刻一遍，哪天这里改了前缀或归一规则，管理端就会静默地读到 0 ——
     * 而且「读到 0」看起来像「没失败过」，比报错更难发现。
     */
    @Override
    public int currentFailureCount(String username) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return 0;
        }
        try {
            String value = redis.opsForValue().get(PREFIX_USER + normalize(username));
            return value == null ? 0 : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            // 值被改坏了，与 checkNotLocked 的处理保持一致：当作没有计数
            log.warn("登录失败计数不是数字，按 0 处理 username={}", username);
            return 0;
        } catch (Exception e) {
            log.error("查询登录失败次数失败（Redis 不可用？）username={}", username, e);
            redisAlerter.alert(ALERT_COMPONENT, e);
            return 0;
        }
    }

    @Override
    public long lockRemainingSeconds(String username) {
        if (!properties.getLoginAttempt().isEnabled()) {
            return 0;
        }
        try {
            return lockedRemainSeconds(PREFIX_USER + normalize(username),
                    properties.getLoginAttempt().getMaxPerUsername());
        } catch (Exception e) {
            log.error("查询登录锁定剩余时间失败（Redis 不可用？）username={}", username, e);
            redisAlerter.alert(ALERT_COMPONENT, e);
            return 0;
        }
    }

    // ---------- 内部 ----------

    /**
     * 计数 +1 并保证有 TTL，返回加完之后的次数。
     * <p>
     * 只有第一次（返回 1）时设过期 —— 后续失败不再续期，
     * 否则攻击者一直尝试，key 永远不过期，用户就永远解不开锁了。
     */
    private int increment(String key, int lockMinutes) {
        Long count = redis.opsForValue().increment(key);
        if (count == null) {
            return 0;
        }
        if (count == 1L) {
            redis.expire(key, Duration.ofMinutes(lockMinutes));
        }
        return count.intValue();
    }

    /**
     * 如果该 key 的计数已达阈值，返回剩余锁定秒数；否则返回 0。
     */
    private long lockedRemainSeconds(String key, int threshold) {
        String value = redis.opsForValue().get(key);
        if (value == null) {
            return 0;
        }
        int count;
        try {
            count = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            // 值被人为改坏了，清掉重来
            log.warn("登录失败计数不是数字（key={} value={}），已清除", key, value);
            redis.delete(key);
            return 0;
        }
        if (count < threshold) {
            return 0;
        }

        Long ttl = redis.getExpire(key);
        // TTL 取不到（-1 没设过期 / -2 key 不存在）时，按配置的锁定时长兜底
        return (ttl == null || ttl <= 0) ? properties.getLoginAttempt().getLockMinutes() * 60L : ttl;
    }

    /**
     * 用户名归一化：转小写 + 截断到列宽。
     * <p>
     * <b>转小写</b>是因为否则攻击者用 {@code Admin} / {@code ADMIN} / {@code aDmin}
     * 轮着试，每次都被当成不同的 key，计数永远到不了阈值。
     * <p>
     * ⚠️ <b>截断是必须的</b>：这个值会被拼进 Redis key（{@code mf:login:fail:u:{用户名}}），
     * 不截的话 key 长度只受请求体大小限制 —— 实测 2000 字符的用户名会造出
     * 2016 字节的 key、TTL 15 分钟，换个用户名就换一个 key，等于一个内存放大面。
     * <p>
     * {@code LoginDTO} 上已经有 {@code @Size(max = 32)} 挡在入口，
     * 这里是防「绕过校验直接调 service」的兜底（同 {@code ResumeServiceImpl} 里
     * 「needsFact 为真时强制清空 rewritten」的写法）。
     */
    private String normalize(String username) {
        if (username == null) {
            return "";
        }
        String lower = username.trim().toLowerCase(Locale.ROOT);
        return lower.length() > MAX_USERNAME_LEN
                ? lower.substring(0, MAX_USERNAME_LEN)
                : lower;
    }
}
