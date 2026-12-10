package com.zest.mindforgeai.service;

/**
 * 用户鉴权信息 Redis 热点缓存服务。
 * <p>
 * 为 JWT 过滤器提供 &lt;1ms 的超高速权限热点解析，避免高频请求连续触发 3 次 SQL 查库：
 * 1. sys_user
 * 2. sys_user_role -&gt; sys_role
 * 3. sys_role_permission -&gt; sys_permission
 *
 * @author crx
 * @since 2026-11-21
 */
import com.zest.mindforgeai.security.LoginUser;

public interface UserAuthCacheService {

    /**
     * 从缓存获取用户鉴权实体。
     *
     * @param userId 用户ID
     * @return 缓存的 LoginUser，若未命中或反序列化失败返回 null
     */
    LoginUser get(Long userId);

    /**
     * 将用户鉴权实体写入缓存（附带 TTL）。
     *
     * @param userId    用户ID
     * @param loginUser 登录实体
     */
    void put(Long userId, LoginUser loginUser);

    /**
     * 淘汰指定用户的鉴权缓存（用户角色分配、状态更新、密码重置时触发）。
     *
     * @param userId 用户ID
     */
    void evict(Long userId);

    /**
     * 淘汰全量用户的鉴权缓存（角色权限定义变更时触发）。
     */
    void evictAll();
}
