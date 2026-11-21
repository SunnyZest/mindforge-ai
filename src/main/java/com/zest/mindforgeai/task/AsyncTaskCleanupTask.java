package com.zest.mindforgeai.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zest.mindforgeai.common.constant.AsyncTaskStatus;
import com.zest.mindforgeai.mapper.SysAsyncTaskMapper;
import com.zest.mindforgeai.mapper.UserAiTaskMapper;
import com.zest.mindforgeai.pojo.entity.SysAsyncTask;
import com.zest.mindforgeai.pojo.entity.UserAiTask;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 异步慢任务后台清理与自愈定时任务。
 * <p>
 * 1. 服务启动时自愈：将因服务重启或崩溃导致的孤儿 PENDING / RUNNING 任务置为 FAILED；
 * 2. 定期巡检：将超过 15 分钟仍未完成的超时僵尸任务标记为 FAILED，释放前端等待。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Component
public class AsyncTaskCleanupTask {

    private static final int TIMEOUT_MINUTES = 15;

    private final SysAsyncTaskMapper taskMapper;
    private final UserAiTaskMapper userTaskMapper;
    private final com.zest.mindforgeai.common.lock.DistributedLockTemplate lockTemplate;

    public AsyncTaskCleanupTask(SysAsyncTaskMapper taskMapper,
                                UserAiTaskMapper userTaskMapper,
                                com.zest.mindforgeai.common.lock.DistributedLockTemplate lockTemplate) {
        this.taskMapper = taskMapper;
        this.userTaskMapper = userTaskMapper;
        this.lockTemplate = lockTemplate;
    }

    /**
     * 容器就绪时执行孤儿任务自愈检查。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverOrphanTasksOnStartup() {
        try {
            int updated = taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                    .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                    .set(SysAsyncTask::getStatus, AsyncTaskStatus.FAILED)
                    .set(SysAsyncTask::getErrorMsg, "服务重启中断，任务已自动终止，请重新提交")
                    .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));

            int userUpdated = userTaskMapper.update(null, Wrappers.<UserAiTask>lambdaUpdate()
                    .eq(UserAiTask::getStatus, "RUNNING")
                    .set(UserAiTask::getStatus, "FAILED")
                    .set(UserAiTask::getErrorMessage, "服务重启中断，任务已自动终止，请重新提交")
                    .set(UserAiTask::getFinishedAt, LocalDateTime.now()));

            if (updated > 0 || userUpdated > 0) {
                log.info("[method=recoverOrphanTasksOnStartup] 发现并自愈重启遗留的孤儿任务 sys={} user={}", updated, userUpdated);
            }
        } catch (Exception e) {
            log.warn("[method=recoverOrphanTasksOnStartup] 启动自愈孤儿任务异常", e);
        }
    }

    /**
     * 每 5 分钟巡检一次超时僵尸任务（基于 Redis 分布式排他锁防多节点并发竞争）。
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    public void cleanupTimedOutTasks() {
        lockTemplate.executeWithLock("mf:lock:task:async-cleanup", java.time.Duration.ofSeconds(30), () -> {
            try {
                LocalDateTime threshold = LocalDateTime.now().minusMinutes(TIMEOUT_MINUTES);
                int updated = taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                        .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                        .lt(SysAsyncTask::getCreatedAt, threshold)
                        .set(SysAsyncTask::getStatus, AsyncTaskStatus.FAILED)
                        .set(SysAsyncTask::getErrorMsg, "任务执行超时已自动终止，请重新发起")
                        .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));

                int userUpdated = userTaskMapper.update(null, Wrappers.<UserAiTask>lambdaUpdate()
                        .eq(UserAiTask::getStatus, "RUNNING")
                        .lt(UserAiTask::getCreatedAt, threshold)
                        .set(UserAiTask::getStatus, "FAILED")
                        .set(UserAiTask::getErrorMessage, "任务执行超时已自动终止，请重新发起")
                        .set(UserAiTask::getFinishedAt, LocalDateTime.now()));

                if (updated > 0 || userUpdated > 0) {
                    log.warn("[method=cleanupTimedOutTasks] 巡检清理超时慢任务 sys={} user={}", updated, userUpdated);
                }
            } catch (Exception e) {
                log.error("[method=cleanupTimedOutTasks] 巡检清理超时慢任务失败", e);
            }
        });
    }
}
