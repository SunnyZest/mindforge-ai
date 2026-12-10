package com.zest.mindforgeai.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.pojo.entity.User;
import com.zest.mindforgeai.service.UserAuthCacheService;
import com.zest.mindforgeai.service.impl.UserAuthCacheServiceImpl;
import com.zest.mindforgeai.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户鉴权 Redis 缓存与鉴权加速单元测试。
 *
 * @author crx
 * @since 2026-11-21
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("用户鉴权 Redis 热点缓存测试")
class UserAuthCacheServiceTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private UserService userService;

    private ObjectMapper objectMapper;
    private UserAuthCacheServiceImpl userAuthCacheService;
    private CustomUserDetailsService customUserDetailsService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        userAuthCacheService = new UserAuthCacheServiceImpl(redis, objectMapper);
        customUserDetailsService = new CustomUserDetailsService(userService, userAuthCacheService);
    }

    @Test
    @DisplayName("缓存未命中时从数据库加载并回填 Redis 缓存")
    void cacheMissLoadsFromDatabaseAndPutsCache() {
        long userId = 1001L;
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(UserAuthCacheServiceImpl.CACHE_PREFIX + userId)).thenReturn(null);

        User mockUser = new User();
        mockUser.setId(userId);
        mockUser.setUsername("testuser");
        mockUser.setPasswordHash("hashed_pw");
        mockUser.setStatus(1);

        when(userService.getById(userId)).thenReturn(mockUser);
        when(userService.listRoleCodes(userId)).thenReturn(List.of("USER"));
        when(userService.listPermissionCodes(userId)).thenReturn(List.of("app:resume:read"));

        LoginUser loginUser = customUserDetailsService.loadUserById(userId);

        assertThat(loginUser).isNotNull();
        assertThat(loginUser.getUserId()).isEqualTo(userId);
        assertThat(loginUser.getUsername()).isEqualTo("testuser");
        assertThat(loginUser.getAuthorities()).extracting("authority")
                .containsExactlyInAnyOrder("ROLE_USER", "app:resume:read");

        verify(valueOperations).set(eq(UserAuthCacheServiceImpl.CACHE_PREFIX + userId), anyString(), eq(Duration.ofMinutes(10)));
    }

    @Test
    @DisplayName("缓存命中时直接返回，零数据库查询（<1ms 鉴权加速）")
    void cacheHitReturnsDirectlyWithoutDatabaseQuery() throws Exception {
        long userId = 1002L;
        UserAuthCacheServiceImpl.CachedUserAuth cached = new UserAuthCacheServiceImpl.CachedUserAuth(
                userId, "cacheduser", "cached_hash", true, List.of("ROLE_ADMIN", "admin:user:list")
        );
        String json = objectMapper.writeValueAsString(cached);

        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(UserAuthCacheServiceImpl.CACHE_PREFIX + userId)).thenReturn(json);

        LoginUser loginUser = customUserDetailsService.loadUserById(userId);

        assertThat(loginUser).isNotNull();
        assertThat(loginUser.getUserId()).isEqualTo(userId);
        assertThat(loginUser.getUsername()).isEqualTo("cacheduser");
        assertThat(loginUser.getAuthorities()).extracting("authority")
                .containsExactlyInAnyOrder("ROLE_ADMIN", "admin:user:list");

        verify(userService, never()).getById(any());
        verify(userService, never()).listRoleCodes(any());
        verify(userService, never()).listPermissionCodes(any());
    }

    @Test
    @DisplayName("淘汰单用户缓存与全量用户缓存")
    void evictAndEvictAll() {
        long userId = 1003L;
        userAuthCacheService.evict(userId);
        verify(redis).delete(UserAuthCacheServiceImpl.CACHE_PREFIX + userId);

        when(redis.keys(UserAuthCacheServiceImpl.CACHE_PREFIX + "*"))
                .thenReturn(Set.of(UserAuthCacheServiceImpl.CACHE_PREFIX + "1", UserAuthCacheServiceImpl.CACHE_PREFIX + "2"));
        userAuthCacheService.evictAll();
        verify(redis).delete(any(Set.class));
    }
}
