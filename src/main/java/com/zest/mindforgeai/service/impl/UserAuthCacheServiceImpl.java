package com.zest.mindforgeai.service.impl;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.security.LoginUser;
import com.zest.mindforgeai.service.UserAuthCacheService;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 基于 Redis 的用户鉴权信息缓存实现。
 *
 * @author crx
 * @since 2026-11-21
 */
@Slf4j
@Service
public class UserAuthCacheServiceImpl implements UserAuthCacheService {

    public static final String CACHE_PREFIX = "auth:user:";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public UserAuthCacheServiceImpl(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public LoginUser get(Long userId) {
        if (userId == null) {
            return null;
        }
        String key = CACHE_PREFIX + userId;
        try {
            String json = redis.opsForValue().get(key);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            CachedUserAuth cached = objectMapper.readValue(json, CachedUserAuth.class);
            return cached.toLoginUser();
        } catch (Exception e) {
            log.warn("[UserAuthCache] 读取鉴权缓存异常 userId={}：{}", userId, e.getMessage());
            return null;
        }
    }

    @Override
    public void put(Long userId, LoginUser loginUser) {
        if (userId == null || loginUser == null) {
            return;
        }
        String key = CACHE_PREFIX + userId;
        try {
            CachedUserAuth cached = CachedUserAuth.from(loginUser);
            String json = objectMapper.writeValueAsString(cached);
            redis.opsForValue().set(key, json, DEFAULT_TTL);
        } catch (Exception e) {
            log.warn("[UserAuthCache] 写入鉴权缓存异常 userId={}：{}", userId, e.getMessage());
        }
    }

    @Override
    public void evict(Long userId) {
        if (userId == null) {
            return;
        }
        String key = CACHE_PREFIX + userId;
        try {
            redis.delete(key);
            log.debug("[UserAuthCache] 淘汰用户鉴权缓存 userId={}", userId);
        } catch (Exception e) {
            log.warn("[UserAuthCache] 淘汰鉴权缓存异常 userId={}：{}", userId, e.getMessage());
        }
    }

    @Override
    public void evictAll() {
        try {
            Set<String> keys = redis.keys(CACHE_PREFIX + "*");
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
                log.info("[UserAuthCache] 淘汰全量用户鉴权缓存 count={}", keys.size());
            }
        } catch (Exception e) {
            log.warn("[UserAuthCache] 淘汰全量鉴权缓存异常：{}", e.getMessage());
        }
    }

    /**
     * 缓存的鉴权快照。
     * <p>
     * ⚠️ 刻意不缓存 password hash：JWT 请求只需要身份和权限，
     * 密码 hash 只在登录校验时由数据库加载。少存一份敏感数据，Redis 被读到的损失更小。
     * {@code ignoreUnknown} 兜住老缓存里已有的 password 字段。
     */
    @Getter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CachedUserAuth {
        private final Long userId;
        private final String username;
        private final boolean enabled;
        private final List<String> authorities;

        @JsonCreator
        public CachedUserAuth(
                @JsonProperty("userId") Long userId,
                @JsonProperty("username") String username,
                @JsonProperty("enabled") boolean enabled,
                @JsonProperty("authorities") List<String> authorities) {
            this.userId = userId;
            this.username = username;
            this.enabled = enabled;
            this.authorities = authorities == null ? Collections.emptyList() : authorities;
        }

        public static CachedUserAuth from(LoginUser loginUser) {
            Collection<? extends GrantedAuthority> auths = loginUser.getAuthorities();
            List<String> authorityStrings = auths == null ? Collections.emptyList() :
                    auths.stream().map(GrantedAuthority::getAuthority).toList();
            return new CachedUserAuth(
                    loginUser.getUserId(),
                    loginUser.getUsername(),
                    loginUser.isEnabled(),
                    authorityStrings
            );
        }

        public LoginUser toLoginUser() {
            List<SimpleGrantedAuthority> grantedAuthorities = authorities.stream()
                    .map(SimpleGrantedAuthority::new)
                    .toList();
            // 缓存路径不参与密码校验，password 传空串即可
            return new LoginUser(userId, username, "", enabled, grantedAuthorities);
        }
    }
}
