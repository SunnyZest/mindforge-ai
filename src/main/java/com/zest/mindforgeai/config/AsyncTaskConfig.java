package com.zest.mindforgeai.config;

import com.zest.mindforgeai.common.context.ContextPropagatingTaskDecorator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 全局 AI 异步长任务线程池配置。
 *
 * @author crx
 * @since 2026-11-20
 */
@Configuration
@EnableAsync
public class AsyncTaskConfig {

    @Bean(name = "aiTaskExecutor")
    public ThreadPoolTaskExecutor aiTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("ai-task-");
        // 统一传递 SecurityContext / TraceId，异步执行器不再依赖每个调用点手写 set/clear
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        // ★ 刻意不用 CallerRunsPolicy：池满时它会把 AI 调用拉回【请求线程】同步执行，
        //   而调用方此时还在事务里 —— 等于用 90 秒的模型调用占死数据库连接和 Tomcat 线程。
        //   这里改为快速失败，由 submitTask 捕获后把任务置 FAILED 并返回 429，
        //   让用户立刻知道「系统忙，稍后再试」，而不是假装提交成功。
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }
}
