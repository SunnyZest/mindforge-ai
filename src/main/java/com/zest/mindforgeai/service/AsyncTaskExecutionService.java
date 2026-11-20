package com.zest.mindforgeai.service;

import org.springframework.security.core.context.SecurityContext;

import java.util.Map;

/**
 * 异步慢任务后台执行服务接口。
 *
 * @author crx
 * @since 2026-11-20
 */
public interface AsyncTaskExecutionService {

    /**
     * 在后台线程池中异步执行任务。
     *
     * @param taskId          任务唯一标识
     * @param userId          发起用户 ID
     * @param username        发起用户名
     * @param taskType        任务类型
     * @param bizId           主业务 ID
     * @param params          任务扩展入参
     * @param securityContext 主线程安全上下文（ThreadLocal）
     * @param traceId         主线程链路追踪 ID
     */
    void execute(String taskId,
                 Long userId,
                 String username,
                 String taskType,
                 String bizId,
                 Map<String, Object> params,
                 SecurityContext securityContext,
                 String traceId);
}
