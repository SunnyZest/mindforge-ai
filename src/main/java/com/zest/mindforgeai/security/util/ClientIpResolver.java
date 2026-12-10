package com.zest.mindforgeai.security.util;

import com.zest.mindforgeai.common.properties.SecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 取客户端真实 IP，供限流和登录失败计数使用。
 * <p>
 * ⚠️ <b>这里有个容易被忽视的安全陷阱。</b>
 * {@code X-Forwarded-For} 是<b>客户端可以随便伪造</b>的请求头。
 * 如果后端前面没有可信代理却无条件读它，攻击者每次请求换一个假 IP，
 * 就能绕过限流和登录失败计数 —— 防护形同虚设。
 * <p>
 * 所以这里由 {@code mindforge.security.trust-forwarded-headers} 控制，
 * <b>默认不信任</b>，直接用 TCP 连接的来源地址。
 * 只有前面确实挂了 Nginx / 网关（并且它会覆盖写入这个头）时才打开。
 *
 * @author crx
 * @since 2026-10-07
 */
@Component
public class ClientIpResolver {

    private static final String HEADER_XFF = "X-Forwarded-For";
    private static final String HEADER_REAL_IP = "X-Real-IP";

    private final SecurityProperties properties;

    public ClientIpResolver(SecurityProperties properties) {
        this.properties = properties;
    }

    public String resolve(HttpServletRequest request) {
        if (properties.isTrustForwardedHeaders()) {
            String forwarded = extractFromXff(request.getHeader(HEADER_XFF));
            if (forwarded != null) {
                return forwarded;
            }
            String realIp = request.getHeader(HEADER_REAL_IP);
            if (StringUtils.hasText(realIp)) {
                return realIp.trim();
            }
        }
        // 不信任代理头时，用 TCP 层拿到的地址 —— 这个伪造不了
        return request.getRemoteAddr();
    }

    /**
     * 从 X-Forwarded-For 里取<b>最靠近本服务的那一跳</b>（最后一个）。
     * <p>
     * 格式是 {@code 客户端IP, 代理1IP, 代理2IP}。
     * <p>
     * ⚠️ <b>不能取第一个</b>：nginx 用 {@code $proxy_add_x_forwarded_for} 时，会把客户端
     * 自带的 XFF <b>原样保留</b>并追加真实 IP。攻击者只要每次请求换一个假的第一个值，
     * 就能换一个限流桶、绕过登录失败锁定。
     * <p>
     * 最后一个值是「离我们最近的、由可信代理写入的地址」，客户端伪造不了。
     * 如果链路里有多层代理，需要保证最外层代理<b>覆盖</b>写入这个头，
     * 否则仍应关闭 {@code trust-forwarded-headers} 直接用 TCP 来源地址。
     */
    private String extractFromXff(String header) {
        if (!StringUtils.hasText(header)) {
            return null;
        }
        int comma = header.lastIndexOf(',');
        String last = (comma >= 0 ? header.substring(comma + 1) : header).trim();
        return StringUtils.hasText(last) ? last : null;
    }
}
