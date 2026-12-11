package com.zest.mindforgeai.config;

import com.zest.mindforgeai.common.properties.GuardRedisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * 双 Redis 连接配置：主 Redis（缓存/业务） + guard Redis（配额/限流/锁定）。
 * <p>
 * ⚠️ 一旦自定义了 {@link org.springframework.data.redis.connection.RedisConnectionFactory}，
 * Spring Boot 的 Redis 自动配置就会退让，所以这里必须把主连接工厂和
 * {@code StringRedisTemplate} 也显式定义出来，并标为 {@link Primary} ——
 * 现有代码里十几处按类型注入 {@code StringRedisTemplate}，不能因为加了 guard 就断掉。
 * <p>
 * guard Redis 不配置 host 时复用主 Redis，并打警告；生产建议单独起一个
 * {@code noeviction} 实例，避免主 Redis 的 {@code allkeys-lru} 把安全键淘汰。
 *
 * @author crx
 * @since 2026-12-10
 */
@Configuration
public class GuardRedisConfig {

    private static final Logger log = LoggerFactory.getLogger(GuardRedisConfig.class);

    @Bean
    @Primary
    public LettuceConnectionFactory redisConnectionFactory(RedisProperties properties) {
        log.info("[Redis] 主 Redis {}:{} db={}",
                properties.getHost(), properties.getPort(), properties.getDatabase());
        return buildFactory(
                properties.getHost(),
                properties.getPort(),
                properties.getPassword(),
                properties.getDatabase(),
                properties.getTimeout());
    }

    @Bean
    @Primary
    public StringRedisTemplate stringRedisTemplate(
            @Qualifier("redisConnectionFactory") LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    @Bean("guardRedisConnectionFactory")
    public LettuceConnectionFactory guardRedisConnectionFactory(RedisProperties main,
                                                               GuardRedisProperties guard) {
        if (!StringUtils.hasText(guard.getHost())) {
            log.warn("[GuardRedis] 未配置独立 guard Redis（mindforge.guard-redis.host），"
                    + "安全计数器回退到主 Redis；生产建议启用独立实例，避免 allkeys-lru 淘汰配额键");
            return buildFactory(
                    main.getHost(),
                    main.getPort(),
                    main.getPassword(),
                    main.getDatabase(),
                    main.getTimeout());
        }
        log.info("[GuardRedis] 使用独立 guard Redis {}:{} db={}",
                guard.getHost(), guard.getPort(), guard.getDatabase());
        return buildFactory(
                guard.getHost(),
                guard.getPort(),
                guard.getPassword(),
                guard.getDatabase(),
                main.getTimeout());
    }

    @Bean("guardStringRedisTemplate")
    public StringRedisTemplate guardStringRedisTemplate(
            @Qualifier("guardRedisConnectionFactory") LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    private LettuceConnectionFactory buildFactory(String host,
                                                  int port,
                                                  String password,
                                                  int database,
                                                  Duration timeout) {
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration();
        standalone.setHostName(StringUtils.hasText(host) ? host : "127.0.0.1");
        standalone.setPort(port > 0 ? port : 6379);
        standalone.setDatabase(database);
        if (StringUtils.hasText(password)) {
            standalone.setPassword(RedisPassword.of(password));
        }

        LettuceClientConfiguration.LettuceClientConfigurationBuilder builder =
                LettuceClientConfiguration.builder();
        if (timeout != null && !timeout.isZero() && !timeout.isNegative()) {
            builder.commandTimeout(timeout);
        }
        return new LettuceConnectionFactory(standalone, builder.build());
    }
}