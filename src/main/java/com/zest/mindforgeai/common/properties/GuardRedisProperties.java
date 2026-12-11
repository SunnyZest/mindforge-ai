package com.zest.mindforgeai.common.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 安全计数器专用 Redis，对应 {@code mindforge.guard-redis.*}。
 * <p>
 * 为什么不能和业务缓存共用同一个 Redis：主 Redis 配了 {@code allkeys-lru}，
 * 内存满时会把配额/限流/登录锁定这些安全键一起淘汰 —— 攻击者只要制造大量缓存键，
 * 就能把配额「洗掉」。独立实例配 {@code noeviction} 后，安全键不会被静默清除。
 * <p>
 * 不配置 {@code host} 时回退到主 Redis（本地开发/没条件加实例时仍可运行，但会打警告）。
 *
 * @author crx
 * @since 2026-12-10
 */
@Data
@Component
@ConfigurationProperties(prefix = "mindforge.guard-redis")
public class GuardRedisProperties {

    /** 独立 guard Redis 主机；留空表示复用主 Redis */
    private String host;

    private int port = 6380;

    private String password;

    private int database = 0;
}