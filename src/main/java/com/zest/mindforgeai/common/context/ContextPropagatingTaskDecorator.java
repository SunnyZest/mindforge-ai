package com.zest.mindforgeai.common.context;

import org.springframework.core.task.TaskDecorator;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 把提交线程的 SecurityContext 和 TraceId 传给线程池任务，并在结束后恢复。
 * <p>
 * 为什么需要它：SecurityContextHolder / TraceIdHolder 默认都是 ThreadLocal，
 * 线程池复用线程时不会自动带过去。以前每个异步入口都要手写
 * {@code setContext(...)} + {@code finally clearContext()}，漏一处就会串用户或丢链路。
 * 统一挂在线程池上之后，新增异步入口不用再记得这件事。
 * <p>
 * ⚠️ 捕获发生在 {@code decorate()} 调用时，也就是任务<b>提交</b>的线程上，
 * 不是任务真正执行的时刻 —— 这正是我们要的「发起请求的人」。
 *
 * @author crx
 * @since 2026-12-12
 */
public class ContextPropagatingTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        SecurityContext capturedContext = SecurityContextHolder.getContext();
        String capturedTraceId = TraceIdHolder.get();

        return () -> {
            SecurityContext previousContext = SecurityContextHolder.getContext();
            String previousTraceId = TraceIdHolder.get();
            try {
                SecurityContextHolder.setContext(capturedContext);
                if (capturedTraceId != null) {
                    TraceIdHolder.set(capturedTraceId);
                } else {
                    TraceIdHolder.clear();
                }
                runnable.run();
            } finally {
                SecurityContextHolder.setContext(previousContext);
                if (previousTraceId != null) {
                    TraceIdHolder.set(previousTraceId);
                } else {
                    TraceIdHolder.clear();
                }
            }
        };
    }
}