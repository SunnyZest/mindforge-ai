package com.zest.mindforgeai.common.web;

import com.zest.mindforgeai.common.constant.WebConstants;
import com.zest.mindforgeai.common.context.TraceIdHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 链路追踪：文档 §8.3 —— X-Request-Id 由前端生成，没有则服务端生成
 *
 * @author crx
 * @since 2026-10-03
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String traceId = request.getHeader(WebConstants.HEADER_REQUEST_ID);
        if (traceId == null || traceId.isBlank()) {
            // 为空通过UUID生成12位traceId
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        }

        // 将traceId添加到holder(slf4j提供的线程级Map)存起来，方便后续get
        TraceIdHolder.set(traceId);
        response.setHeader(WebConstants.HEADER_REQUEST_ID, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TraceIdHolder.clear();
        }
    }
}
