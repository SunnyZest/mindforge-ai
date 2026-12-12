package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.AsyncTaskStatus;
import com.zest.mindforgeai.common.constant.AsyncTaskType;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.exception.ParamInvalidException;
import com.zest.mindforgeai.common.exception.ResourceNotFoundException;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.JobMapper;
import com.zest.mindforgeai.mapper.ResumeMapper;
import com.zest.mindforgeai.mapper.SysAsyncTaskMapper;
import com.zest.mindforgeai.pojo.dto.TaskSubmitDTO;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.Job;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.entity.SysAsyncTask;
import com.zest.mindforgeai.pojo.vo.AsyncTaskEventVO;
import com.zest.mindforgeai.pojo.vo.AsyncTaskStatusVO;
import com.zest.mindforgeai.pojo.vo.AsyncTaskVO;
import com.zest.mindforgeai.pojo.vo.TaskSubmitResultVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import com.zest.mindforgeai.service.AsyncTaskExecutionService;
import com.zest.mindforgeai.service.AsyncTaskService;
import com.zest.mindforgeai.service.UserAiTaskService;
import com.zest.mindforgeai.service.support.AsyncTaskBroadcaster;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 全局异步慢任务服务实现。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Service
public class AsyncTaskServiceImpl implements AsyncTaskService {

    private static final long SSE_TIMEOUT_MILLIS = 180_000L;
    private static final int IDEMPOTENT_WINDOW_MINUTES = 5;
    /**
     * 任务多久没进入终态就判定为「僵尸」。
     * <p>
     * ⚠️ 必须大于下游最慢的合法耗时，否则会把「还在正常跑」的任务误判失败：
     * Java 调 Python 的 read-timeout 是 660 秒（11 分钟），而简历优化/面试报告
     * 最慢可以跑到 10 分钟以上。这里取 15 分钟，留出余量。
     */
    private static final int STALE_TASK_MINUTES = 15;
    private static final String CANCEL_KEY_PREFIX = "mf:task:cancel:";
    /** 取消标记的存活时间：比任务本身的最长生命周期再长一点即可，避免 Redis 堆积 */
    private static final Duration CANCEL_FLAG_TTL = Duration.ofHours(2);

    private final SysAsyncTaskMapper taskMapper;
    private final AsyncTaskExecutionService asyncExecutionService;
    private final AsyncTaskBroadcaster broadcaster;
    private final ObjectMapper objectMapper;
    private final ResumeMapper resumeMapper;
    private final JobMapper jobMapper;
    private final InterviewMapper interviewMapper;
    private final StringRedisTemplate redis;
    private final UserAiTaskService userAiTaskService;
    private final ThreadPoolTaskExecutor aiTaskExecutor;
    private final AbuseGuardService abuseGuardService;

    public AsyncTaskServiceImpl(SysAsyncTaskMapper taskMapper,
                                AsyncTaskExecutionService asyncExecutionService,
                                AsyncTaskBroadcaster broadcaster,
                                ObjectMapper objectMapper,
                                ResumeMapper resumeMapper,
                                JobMapper jobMapper,
                                InterviewMapper interviewMapper,
                                StringRedisTemplate redis,
                                UserAiTaskService userAiTaskService,
                                @Qualifier("aiTaskExecutor") ThreadPoolTaskExecutor aiTaskExecutor,
                                AbuseGuardService abuseGuardService) {
        this.taskMapper = taskMapper;
        this.asyncExecutionService = asyncExecutionService;
        this.broadcaster = broadcaster;
        this.objectMapper = objectMapper;
        this.resumeMapper = resumeMapper;
        this.jobMapper = jobMapper;
        this.interviewMapper = interviewMapper;
        this.redis = redis;
        this.userAiTaskService = userAiTaskService;
        this.aiTaskExecutor = aiTaskExecutor;
        this.abuseGuardService = abuseGuardService;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskSubmitResultVO submitTask(TaskSubmitDTO dto) {
        AsyncTaskType type = validateTaskType(dto.getTaskType());
        Long userId = SecurityUtils.getUserId();
        String username = SecurityUtils.getUsername();

        log.info("[method=submitTask] 收到任务提交请求 userId={} taskType={} bizId={}",
                userId, dto.getTaskType(), dto.getBizId());
        validateResourceOwnership(userId, type, dto.getBizId(), dto.getParams());

        SysAsyncTask existingTask = findIdempotentTask(userId, dto.getTaskType(), dto.getBizId());
        if (existingTask != null) {
            log.info("[method=submitTask] 命中幂等防并发，复用活跃任务 userId={} taskId={}", userId, existingTask.getId());
            return new TaskSubmitResultVO(existingTask.getId(), existingTask.getStatus(), type.getEstimatedSeconds());
        }

        // ★ 每用户活跃任务上限：防止一个账号通过提交大量不同的 bizId 占满队列，
        //   让其他用户的任务排不进来。这里用 DB 计数（多实例一致），
        //   并发窗口最多多放行一两个，真正的硬上限仍是线程池 + 队列。
        int maxActivePerUser = abuseGuardService.getAsyncMaxPerUser();
        if (maxActivePerUser > 0) {
            long activeTasks = taskMapper.selectCount(Wrappers.<SysAsyncTask>lambdaQuery()
                    .eq(SysAsyncTask::getUserId, userId)
                    .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                    .ge(SysAsyncTask::getCreatedAt, LocalDateTime.now().minusMinutes(STALE_TASK_MINUTES)));
            if (activeTasks >= maxActivePerUser) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "后台任务数已达上限，请等待当前任务完成后再试");
            }
        }

        ensureExecutorCapacity();
        SysAsyncTask task;
        try {
            task = createAndSaveTask(userId, dto.getTaskType(), dto.getBizId());
        } catch (DuplicateKeyException e) {
            // ★ 真正的并发兜底在这里，不在上面的 Redis「锁」。
            //   sys_async_task 上有 (user_id, task_type, biz_id) 的活跃态唯一索引，
            //   两个请求同时提交时，数据库只会放行一个，另一个撞索引。
            //   这时把赢家的任务返回给输家，用户看到的是同一个任务，而不是两条重复任务。
            SysAsyncTask winner = findIdempotentTask(userId, dto.getTaskType(), dto.getBizId());
            if (winner != null) {
                log.info("[method=submitTask] 并发提交被唯一索引拦截，复用已有任务 userId={} taskId={}",
                        userId, winner.getId());
                return new TaskSubmitResultVO(winner.getId(), winner.getStatus(), type.getEstimatedSeconds());
            }
            // 查不到说明赢家刚好已经结束（状态离开活跃态），这次提交本身没有错，让用户重试
            log.warn("[method=submitTask] 唯一索引冲突但未查到活跃任务，请重试 userId={}", userId);
            throw new BizException(ErrorCode.STATUS_CONFLICT, "任务正在提交中，请稍后重试");
        }
        dispatchAfterCommit(task.getId(), userId, username, dto);
        return new TaskSubmitResultVO(task.getId(), task.getStatus(), type.getEstimatedSeconds());
    }

    @Override
    public AsyncTaskVO getActiveTask(String taskType, String bizId) {
        Long userId = SecurityUtils.getUserId();
        log.info("[method=getActiveTask] 查询活跃任务 userId={} taskType={} bizId={}", userId, taskType, bizId);

        LambdaQueryWrapper<SysAsyncTask> wrapper = Wrappers.<SysAsyncTask>lambdaQuery()
                .eq(SysAsyncTask::getUserId, userId)
                .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                .orderByDesc(SysAsyncTask::getCreatedAt)
                .last("LIMIT 1");

        if (StringUtils.hasText(taskType)) {
            wrapper.eq(SysAsyncTask::getTaskType, taskType);
        }
        if (StringUtils.hasText(bizId)) {
            wrapper.eq(SysAsyncTask::getBizId, bizId);
        }

        SysAsyncTask task = taskMapper.selectOne(wrapper);
        if (task == null) {
            return null;
        }

        // 僵尸超时自动判定与兜底清理
        if (isStaleTask(task)) {
            healStaleTask(task);
            return null;
        }
        return AsyncTaskVO.fromEntity(task);
    }

    @Override
    public AsyncTaskStatusVO getTaskStatus(String taskId) {
        Long userId = SecurityUtils.getUserId();
        SysAsyncTask task = taskMapper.selectOne(Wrappers.<SysAsyncTask>lambdaQuery()
                .eq(SysAsyncTask::getId, taskId)
                .eq(SysAsyncTask::getUserId, userId));

        if (task == null) {
            log.warn("[method=getTaskStatus] 任务不存在或越权访问 userId={} taskId={}", userId, taskId);
            throw new ResourceNotFoundException("AsyncTask", taskId);
        }

        if (isStaleTask(task)) {
            healStaleTask(task);
        }
        return buildStatusVO(task);
    }

    @Override
    public SseEmitter subscribeTaskStream(String taskId) {
        Long userId = SecurityUtils.getUserId();
        SysAsyncTask task = taskMapper.selectOne(Wrappers.<SysAsyncTask>lambdaQuery()
                .eq(SysAsyncTask::getId, taskId)
                .eq(SysAsyncTask::getUserId, userId));

        if (task == null) {
            log.warn("[method=subscribeTaskStream] 任务不存在或越权访问 userId={} taskId={}", userId, taskId);
            throw new ResourceNotFoundException("AsyncTask", taskId);
        }

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MILLIS);
        if (isTerminalStatus(task.getStatus())) {
            sendTerminalEvent(emitter, task);
            return emitter;
        }

        sendInitialEvent(emitter, task);
        broadcaster.register(taskId, emitter);
        return emitter;
    }

    @Override
    public List<AsyncTaskVO> listRecentTasks(int limit) {
        Long userId = SecurityUtils.getUserId();
        int safeLimit = Math.max(1, Math.min(limit, 50));
        log.info("[method=listRecentTasks] 查询用户最近任务列表 userId={} limit={}", userId, safeLimit);

        List<SysAsyncTask> list = taskMapper.selectList(Wrappers.<SysAsyncTask>lambdaQuery()
                .eq(SysAsyncTask::getUserId, userId)
                .orderByDesc(SysAsyncTask::getCreatedAt)
                .last("LIMIT " + safeLimit));

        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        return list.stream().map(AsyncTaskVO::fromEntity).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AsyncTaskStatusVO cancelTask(String taskId) {
        Long userId = SecurityUtils.getUserId();
        SysAsyncTask task = taskMapper.selectOne(Wrappers.<SysAsyncTask>lambdaQuery()
                .eq(SysAsyncTask::getId, taskId)
                .eq(SysAsyncTask::getUserId, userId));

        if (task == null) {
            throw new ResourceNotFoundException("AsyncTask", taskId);
        }
        if (isTerminalStatus(task.getStatus())) {
            return buildStatusVO(task);
        }

        // 先写取消标记：执行线程在每个阶段前后都会检查它，看到就主动放弃，
        // 不再把 LLM 结果写回数据库。标记先于状态更新，避免「状态已 FAILED、
        // 但执行线程还没来得及看到」的竞态窗口。
        markCancelled(taskId);

        task.setStatus(AsyncTaskStatus.FAILED);
        task.setCurrentStage("CANCELLED");
        task.setErrorMsg("用户主动取消任务");
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);

        broadcaster.broadcast(taskId, new AsyncTaskEventVO()
                .setTaskId(taskId)
                .setStatus(AsyncTaskStatus.FAILED)
                .setStage("CANCELLED")
                .setProgress(task.getProgress())
                .setErrorMsg("用户主动取消任务"));
        broadcaster.complete(taskId);
        syncUserAiTaskCancel(taskId, task);
        log.info("[method=cancelTask] 用户成功取消任务 userId={} taskId={}", userId, taskId);
        return buildStatusVO(task);
    }

    /**
     * 事务提交后再派发异步执行。
     * <p>
     * ⚠️ <b>为什么不能在事务内直接 {@code dispatchExecution}</b>：
     * {@code @Async} 会立刻把任务交给另一个线程，而那个线程可能先于当前事务提交
     * 去读 {@code sys_async_task} —— 读到的是「不存在」，随后的 update 影响 0 行，
     * 任务永远停在 PENDING。注册 afterCommit 可以保证执行线程一定能看到这行数据。
     */
    private void dispatchAfterCommit(String taskId, Long userId, String username, TaskSubmitDTO dto) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            dispatchExecution(taskId, userId, username, dto);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                dispatchExecution(taskId, userId, username, dto);
            }

            @Override
            public void afterCompletion(int status) {
                // 回滚时任务行根本不存在，不需要派发；这里只做日志，方便排查
                if (status != STATUS_COMMITTED) {
                    log.warn("[method=submitTask] 事务回滚，取消派发 taskId={}", taskId);
                }
            }
        });
    }

    private AsyncTaskType validateTaskType(String taskType) {
        AsyncTaskType type = AsyncTaskType.fromCode(taskType);
        if (type == null) {
            throw new ParamInvalidException("不支持的任务类型: " + taskType);
        }
        return type;
    }

    private void markCancelled(String taskId) {
        try {
            redis.opsForValue().set(CANCEL_KEY_PREFIX + taskId, "1", CANCEL_FLAG_TTL);
        } catch (Exception e) {
            // Redis 不可用时不阻断取消：状态已经置 FAILED，执行线程的终态条件更新
            // 仍然能防止它把结果覆盖回 SUCCESS
            log.warn("[method=markCancelled] 写入取消标记失败，降级为仅状态更新 taskId={}", taskId, e);
        }
    }

    private void validateResourceOwnership(Long userId, AsyncTaskType type, String bizId, Map<String, Object> params) {
        if (!StringUtils.hasText(bizId)) {
            throw new ParamInvalidException("关联业务ID不能为空");
        }
        switch (type) {
            case RESUME_OPTIMIZE -> checkResumeOwnership(userId, bizId);
            case JOB_MATCH -> checkJobMatchOwnership(userId, bizId, params);
            case INTERVIEW_GENERATE, INTERVIEW_REPORT -> checkInterviewOwnership(userId, bizId);
        }
    }

    private void checkResumeOwnership(Long userId, String bizId) {
        Long resumeId = parseId(bizId, "bizId");
        Resume resume = resumeMapper.selectById(resumeId);
        if (resume == null || !userId.equals(resume.getUserId())) {
            throw new ResourceNotFoundException("Resume", bizId);
        }
    }

    private void checkJobMatchOwnership(Long userId, String bizId, Map<String, Object> params) {
        String resumeIdStr;
        String jobIdStr;
        if (bizId.contains(":")) {
            String[] parts = bizId.split(":", 2);
            resumeIdStr = parts[0];
            jobIdStr = parts[1];
        } else {
            resumeIdStr = bizId;
            jobIdStr = params != null && params.get("jobId") != null ? String.valueOf(params.get("jobId")) : null;
        }
        checkResumeOwnership(userId, resumeIdStr);
        if (StringUtils.hasText(jobIdStr)) {
            Long jobId = parseId(jobIdStr, "jobId");
            Job job = jobMapper.selectById(jobId);
            if (job == null || !userId.equals(job.getUserId())) {
                throw new ResourceNotFoundException("Job", jobId);
            }
        }
    }

    private void checkInterviewOwnership(Long userId, String bizId) {
        Long interviewId = parseId(bizId, "bizId");
        Interview interview = interviewMapper.selectById(interviewId);
        if (interview == null || !userId.equals(interview.getUserId())) {
            throw new ResourceNotFoundException("Interview", bizId);
        }
    }

    private Long parseId(String idStr, String paramName) {
        try {
            return Long.valueOf(idStr.trim());
        } catch (Exception e) {
            throw new ParamInvalidException(paramName + " 非法ID格式: " + idStr);
        }
    }

    private SysAsyncTask findIdempotentTask(Long userId, String taskType, String bizId) {
        LocalDateTime windowStartTime = LocalDateTime.now().minusMinutes(IDEMPOTENT_WINDOW_MINUTES);
        return taskMapper.selectOne(Wrappers.<SysAsyncTask>lambdaQuery()
                .eq(SysAsyncTask::getUserId, userId)
                .eq(SysAsyncTask::getTaskType, taskType)
                .eq(SysAsyncTask::getBizId, bizId)
                .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                .ge(SysAsyncTask::getCreatedAt, windowStartTime)
                .orderByDesc(SysAsyncTask::getCreatedAt)
                .last("LIMIT 1"));
    }

    private SysAsyncTask createAndSaveTask(Long userId, String taskType, String bizId) {
        String taskId = "task_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        SysAsyncTask task = new SysAsyncTask()
                .setId(taskId)
                .setUserId(userId)
                .setTaskType(taskType)
                .setBizId(bizId)
                .setStatus(AsyncTaskStatus.PENDING)
                .setProgress(0)
                .setCurrentStage("PENDING")
                .setCreatedAt(LocalDateTime.now())
                .setUpdatedAt(LocalDateTime.now());
        taskMapper.insert(task);
        return task;
    }

    private void dispatchExecution(String taskId, Long userId, String username, TaskSubmitDTO dto) {
        try {
            // SecurityContext / TraceId 由 aiTaskExecutor 的 TaskDecorator 在提交时捕获
            asyncExecutionService.execute(taskId, userId, username, dto.getTaskType(),
                    dto.getBizId(), dto.getParams());
        } catch (TaskRejectedException e) {
            // 线程池已满：任务行已经提交，绝不能让它永远停在 PENDING。
            // 这里吞掉异常（afterCommit 抛异常会污染已完成的事务提交），改为把任务置为失败，
            // 前端通过任务状态 / SSE 拿到「系统繁忙」，可以重新发起。
            log.error("[method=dispatchExecution] 线程池拒绝任务，置为失败 taskId={}", taskId, e);
            failRejectedTask(taskId);
        } catch (RuntimeException e) {
            // afterCommit 阶段抛异常会冒泡到提交事务的调用方，语义已经变成「提交失败」，
            // 但数据其实已经落库。这里同样吞掉并把任务置失败，保持状态机一致。
            log.error("[method=dispatchExecution] 派发异步任务异常，置为失败 taskId={}", taskId, e);
            failRejectedTask(taskId);
        }
    }

    /**
     * 提交前先看线程池水位，池满直接返回 429，避免「受理了却排不上队」。
     * <p>
     * 这里是<b>尽力而为</b>的检查：真正兜底仍在 {@link #dispatchExecution} 的拒绝异常处理。
     */
    private void ensureExecutorCapacity() {
        ThreadPoolTaskExecutor executor = aiTaskExecutor;
        if (executor == null) {
            return;
        }
        int active = executor.getActiveCount();
        int max = executor.getMaxPoolSize();
        int remaining = executor.getThreadPoolExecutor().getQueue().remainingCapacity();
        if (active >= max && remaining <= 0) {
            log.warn("[method=ensureExecutorCapacity] AI 线程池已满，拒绝新任务 active={} max={}", active, max);
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "AI 任务排队已满，请稍后重试");
        }
    }

    private void failRejectedTask(String taskId) {
        String errorMsg = "系统繁忙，任务未能开始执行，请稍后重试";
        try {
            taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                    .eq(SysAsyncTask::getId, taskId)
                    .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                    .set(SysAsyncTask::getStatus, AsyncTaskStatus.FAILED)
                    .set(SysAsyncTask::getProgress, 100)
                    .set(SysAsyncTask::getCurrentStage, "REJECTED")
                    .set(SysAsyncTask::getErrorMsg, errorMsg)
                    .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));
        } catch (Exception e) {
            log.error("[method=failRejectedTask] 回写任务失败状态异常 taskId={}", taskId, e);
        }
        broadcaster.broadcast(taskId, new AsyncTaskEventVO()
                .setTaskId(taskId)
                .setStatus(AsyncTaskStatus.FAILED)
                .setStage("REJECTED")
                .setProgress(100)
                .setLog(errorMsg)
                .setErrorMsg(errorMsg));
        broadcaster.complete(taskId);
        try {
            userAiTaskService.recordTaskFailure(taskId, errorMsg, 0);
        } catch (Exception e) {
            log.warn("[method=failRejectedTask] 同步慢任务失败状态异常 taskId={}", taskId, e);
        }
    }

    private AsyncTaskStatusVO buildStatusVO(SysAsyncTask task) {
        AsyncTaskStatusVO vo = new AsyncTaskStatusVO()
                .setTaskId(task.getId())
                .setTaskType(task.getTaskType())
                .setBizId(task.getBizId())
                .setStatus(task.getStatus())
                .setProgress(task.getProgress())
                .setCurrentStage(task.getCurrentStage())
                .setErrorMsg(task.getErrorMsg())
                .setCreatedAt(task.getCreatedAt())
                .setUpdatedAt(task.getUpdatedAt());

        if (StringUtils.hasText(task.getResultJson())) {
            try {
                vo.setResult(objectMapper.readTree(task.getResultJson()));
            } catch (Exception e) {
                log.warn("[method=buildStatusVO] 解析 resultJson 异常 taskId={}", task.getId(), e);
                vo.setResult(task.getResultJson());
            }
        }
        return vo;
    }

    private boolean isTerminalStatus(String status) {
        return AsyncTaskStatus.SUCCESS.equals(status) || AsyncTaskStatus.FAILED.equals(status);
    }

    private boolean isStaleTask(SysAsyncTask task) {
        if (isTerminalStatus(task.getStatus())) {
            return false;
        }
        return task.getCreatedAt() != null &&
                task.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(STALE_TASK_MINUTES));
    }

    private void healStaleTask(SysAsyncTask task) {
        log.warn("[method=healStaleTask] 任务已超时，自动执行自愈置为 FAILED taskId={}", task.getId());
        task.setStatus(AsyncTaskStatus.FAILED);
        task.setCurrentStage("TIMED_OUT");
        task.setErrorMsg("任务执行超时已终止，请重新发起");
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);
        syncUserAiTaskTimeout(task);
    }

    private void syncUserAiTaskCancel(String taskId, SysAsyncTask task) {
        try {
            int elapsed = task.getCreatedAt() != null
                    ? (int) Duration.between(task.getCreatedAt(), LocalDateTime.now()).toSeconds()
                    : 0;
            userAiTaskService.recordTaskFailure(taskId, "用户主动取消任务", elapsed);
        } catch (Exception e) {
            log.warn("[method=syncUserAiTaskCancel] 同步慢任务取消失败状态异常 taskId={}", taskId, e);
        }
    }

    private void syncUserAiTaskTimeout(SysAsyncTask task) {
        try {
            int elapsed = task.getCreatedAt() != null
                    ? (int) Duration.between(task.getCreatedAt(), LocalDateTime.now()).toSeconds()
                    : 0;
            userAiTaskService.recordTaskFailure(task.getId(), "任务执行超时已终止，请重新发起", elapsed);
        } catch (Exception e) {
            log.warn("[method=syncUserAiTaskTimeout] 同步慢任务超时失败状态异常 taskId={}", task.getId(), e);
        }
    }

    private void sendTerminalEvent(SseEmitter emitter, SysAsyncTask task) {
        try {
            boolean success = AsyncTaskStatus.SUCCESS.equals(task.getStatus());
            emitter.send(SseEmitter.event()
                    .name("task_event")
                    .data(new AsyncTaskEventVO()
                            .setTaskId(task.getId())
                            .setStatus(task.getStatus())
                            .setStage(task.getCurrentStage())
                            .setProgress(task.getProgress())
                            .setLog(success ? "任务已成功执行完成" : task.getErrorMsg()),
                            MediaType.APPLICATION_JSON));
            emitter.complete();
        } catch (IOException e) {
            log.debug("[method=sendTerminalEvent] 终态推送连接已关闭 taskId={}", task.getId());
        }
    }

    private void sendInitialEvent(SseEmitter emitter, SysAsyncTask task) {
        try {
            emitter.send(SseEmitter.event()
                    .name("task_event")
                    .data(new AsyncTaskEventVO()
                            .setTaskId(task.getId())
                            .setStatus(task.getStatus())
                            .setStage(task.getCurrentStage())
                            .setProgress(task.getProgress())
                            .setLog("任务进行中，正在监听后台进展..."),
                            MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            log.warn("[method=sendInitialEvent] 初始帧推送异常 taskId={}", task.getId(), e);
        }
    }
}
