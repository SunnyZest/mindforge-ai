package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.AsyncTaskStatus;
import com.zest.mindforgeai.common.constant.AsyncTaskType;
import com.zest.mindforgeai.common.context.TraceIdHolder;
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
import com.zest.mindforgeai.service.AsyncTaskBroadcaster;
import com.zest.mindforgeai.service.AsyncTaskExecutionService;
import com.zest.mindforgeai.service.AsyncTaskService;
import com.zest.mindforgeai.service.UserAiTaskService;
import com.zest.mindforgeai.utils.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
    private static final int STALE_TASK_MINUTES = 10;
    private static final String LOCK_PREFIX = "mf:task:lock:";

    private final SysAsyncTaskMapper taskMapper;
    private final AsyncTaskExecutionService asyncExecutionService;
    private final AsyncTaskBroadcaster broadcaster;
    private final ObjectMapper objectMapper;
    private final ResumeMapper resumeMapper;
    private final JobMapper jobMapper;
    private final InterviewMapper interviewMapper;
    private final StringRedisTemplate redis;
    private final UserAiTaskService userAiTaskService;

    public AsyncTaskServiceImpl(SysAsyncTaskMapper taskMapper,
                                AsyncTaskExecutionService asyncExecutionService,
                                AsyncTaskBroadcaster broadcaster,
                                ObjectMapper objectMapper,
                                ResumeMapper resumeMapper,
                                JobMapper jobMapper,
                                InterviewMapper interviewMapper,
                                StringRedisTemplate redis,
                                UserAiTaskService userAiTaskService) {
        this.taskMapper = taskMapper;
        this.asyncExecutionService = asyncExecutionService;
        this.broadcaster = broadcaster;
        this.objectMapper = objectMapper;
        this.resumeMapper = resumeMapper;
        this.jobMapper = jobMapper;
        this.interviewMapper = interviewMapper;
        this.redis = redis;
        this.userAiTaskService = userAiTaskService;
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

        // Redis 轻量防并发双击锁
        acquireConcurrentLock(userId, dto.getTaskType(), dto.getBizId());

        SysAsyncTask existingTask = findIdempotentTask(userId, dto.getTaskType(), dto.getBizId());
        if (existingTask != null) {
            log.info("[method=submitTask] 命中幂等防并发，复用活跃任务 userId={} taskId={}", userId, existingTask.getId());
            return new TaskSubmitResultVO(existingTask.getId(), existingTask.getStatus(), type.getEstimatedSeconds());
        }

        SysAsyncTask task = createAndSaveTask(userId, dto.getTaskType(), dto.getBizId());
        dispatchExecution(task.getId(), userId, username, dto);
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

    private AsyncTaskType validateTaskType(String taskType) {
        AsyncTaskType type = AsyncTaskType.fromCode(taskType);
        if (type == null) {
            throw new ParamInvalidException("不支持的任务类型: " + taskType);
        }
        return type;
    }

    private void acquireConcurrentLock(Long userId, String taskType, String bizId) {
        String lockKey = LOCK_PREFIX + userId + ":" + taskType + ":" + bizId;
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(3));
            if (Boolean.FALSE.equals(acquired)) {
                log.warn("[method=acquireConcurrentLock] 并发重复提交，等待已有任务完成 userId={} taskType={} bizId={}",
                        userId, taskType, bizId);
                Thread.sleep(100);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("[method=acquireConcurrentLock] Redis 加锁降级", e);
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
        SecurityContext securityContext = SecurityContextHolder.getContext();
        String traceId = TraceIdHolder.get();
        asyncExecutionService.execute(taskId, userId, username, dto.getTaskType(),
                dto.getBizId(), dto.getParams(), securityContext, traceId);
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
