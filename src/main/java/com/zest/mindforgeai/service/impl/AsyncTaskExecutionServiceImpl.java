package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.AsyncTaskStatus;
import com.zest.mindforgeai.common.constant.AsyncTaskType;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.exception.ParamInvalidException;
import com.zest.mindforgeai.common.metrics.PerfMetricsRecorder;
import com.zest.mindforgeai.mapper.SysAsyncTaskMapper;
import com.zest.mindforgeai.pojo.dto.ResumeMatchDTO;
import com.zest.mindforgeai.pojo.dto.ResumeOptimizeDTO;
import com.zest.mindforgeai.pojo.entity.SysAsyncTask;
import com.zest.mindforgeai.pojo.vo.AsyncTaskEventVO;
import com.zest.mindforgeai.service.AsyncTaskExecutionService;
import com.zest.mindforgeai.service.InterviewService;
import com.zest.mindforgeai.service.support.AsyncTaskBroadcaster;
import com.zest.mindforgeai.service.ResumeJobAnalysisService;
import com.zest.mindforgeai.service.ResumeService;
import com.zest.mindforgeai.service.UserAiTaskService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 异步长任务后台执行服务实现。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Service
public class AsyncTaskExecutionServiceImpl implements AsyncTaskExecutionService {

    private final SysAsyncTaskMapper taskMapper;
    private final ResumeService resumeService;
    private final ResumeJobAnalysisService analysisService;
    private final InterviewService interviewService;
    private final AsyncTaskBroadcaster broadcaster;
    private final UserAiTaskService userAiTaskService;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redis;
    private final PerfMetricsRecorder perfMetrics;

    public AsyncTaskExecutionServiceImpl(SysAsyncTaskMapper taskMapper,
                                         ResumeService resumeService,
                                         ResumeJobAnalysisService analysisService,
                                         InterviewService interviewService,
                                         AsyncTaskBroadcaster broadcaster,
                                         UserAiTaskService userAiTaskService,
                                         ObjectMapper objectMapper,
                                         StringRedisTemplate redis,
                                         PerfMetricsRecorder perfMetrics) {
        this.taskMapper = taskMapper;
        this.resumeService = resumeService;
        this.analysisService = analysisService;
        this.interviewService = interviewService;
        this.broadcaster = broadcaster;
        this.userAiTaskService = userAiTaskService;
        this.objectMapper = objectMapper;
        this.redis = redis;
        this.perfMetrics = perfMetrics;
    }

    @Override
    @Async("aiTaskExecutor")
    public void execute(String taskId,
                        Long userId,
                        String username,
                        String taskType,
                        String bizId,
                        Map<String, Object> params) {
        log.info("[method=execute] 异步任务开始执行 taskId={} userId={} taskType={} bizId={}",
                taskId, userId, taskType, bizId);

        long start = System.nanoTime();
        // null = 被取消，不计入耗时统计（失败率只统计真正执行完的任务）
        Boolean outcome = null;
        try {
            // 排队期间用户就可能已经点了取消：此时不能再把 user_ai_task 拉回 RUNNING
            if (isCancelled(taskId)) {
                log.info("[method=execute] 任务在排队期间已被取消，跳过执行 taskId={}", taskId);
                return;
            }
            recordQueueWait(taskId, taskType);
            syncUserAiTaskStart(taskId, userId, taskType, bizId);
            updateStage(taskId, "PREPARING", 10, "任务已启动，正在准备运行环境...");
            Object resultObj = dispatchBusiness(taskType, bizId, params, taskId);
            if (isCancelled(taskId)) {
                // 业务方法已经把结果写进各自的表（简历优化/面试报告），这里不再把
                // 任务中心状态覆盖回 SUCCESS —— 用户已经明确取消，以取消为准。
                log.info("[method=execute] 任务执行完成但已被取消，丢弃任务中心结果 taskId={}", taskId);
                return;
            }
            handleSuccess(taskId, resultObj);
            outcome = true;
            log.info("[method=execute] 异步任务执行成功 taskId={} taskType={}", taskId, taskType);
        } catch (TaskCancelledException e) {
            // 用户已取消：cancelTask 已经把任务中心与 user_ai_task 写成终态，
            // 这里必须静默退出，绝不能再走 handleFailure 把 CANCELLED 覆盖成 FAILED。
            log.info("[method=execute] 任务已被用户取消，终止执行 taskId={}", taskId);
        } catch (BizException e) {
            handleFailure(taskId, e.getMessage(), e);
            outcome = false;
        } catch (Exception e) {
            log.error("[method=execute] 异步任务执行未知异常 taskId={} taskType={}", taskId, taskType, e);
            handleFailure(taskId, "系统内部异常，请稍后重试", e);
            outcome = false;
        } finally {
            if (outcome != null) {
                perfMetrics.recordAsyncTask(taskType,
                        (System.nanoTime() - start) / 1_000_000, outcome);
            }
            broadcaster.complete(taskId);
        }
    }

    /** 排队耗时 = 真正开始执行的时间 - 任务提交时间。 */
    private void recordQueueWait(String taskId, String taskType) {
        try {
            SysAsyncTask task = taskMapper.selectById(taskId);
            if (task != null && task.getCreatedAt() != null) {
                long waitMs = Math.max(0,
                        Duration.between(task.getCreatedAt(), LocalDateTime.now()).toMillis());
                perfMetrics.recordAsyncQueueWait(taskType, waitMs);
            }
        } catch (Exception e) {
            log.debug("[method=execute] 记录排队耗时失败 taskId={}：{}", taskId, e.getMessage());
        }
    }

    private Object dispatchBusiness(String taskType, String bizId, Map<String, Object> params, String taskId) {
        AsyncTaskType type = AsyncTaskType.fromCode(taskType);
        if (type == null) {
            throw new ParamInvalidException("不支持的任务类型: " + taskType);
        }
        return switch (type) {
            case RESUME_OPTIMIZE -> executeResumeOptimize(bizId, params, taskId);
            case JOB_MATCH -> executeJobMatch(bizId, params, taskId);
            case INTERVIEW_GENERATE -> executeInterviewGenerate(bizId, taskId);
            case INTERVIEW_REPORT -> executeInterviewReport(bizId, taskId);
        };
    }

    private Object executeResumeOptimize(String bizId, Map<String, Object> params, String taskId) {
        updateStage(taskId, "OPTIMIZING", 35, "正在针对岗位要求深度诊断简历并生成改进建议...");
        ResumeOptimizeDTO dto = buildResumeOptimizeDTO(params);
        return resumeService.optimize(Long.valueOf(bizId), dto);
    }

    private Object executeJobMatch(String bizId, Map<String, Object> params, String taskId) {
        updateStage(taskId, "MATCHING", 35, "正在多维度比对简历技能经验与职位要求...");
        ResumeMatchDTO dto = buildResumeMatchDTO(bizId, params);
        return analysisService.analyze(dto);
    }

    private Object executeInterviewGenerate(String bizId, String taskId) {
        updateStage(taskId, "GENERATING", 35, "正在结合候选人画像与目标岗位生成模拟面试考题...");
        return interviewService.generate(Long.valueOf(bizId));
    }

    private Object executeInterviewReport(String bizId, String taskId) {
        updateStage(taskId, "EVALUATING", 35, "正在全面复盘面试答题表现并生成评估报告...");
        return interviewService.finish(Long.valueOf(bizId));
    }

    private ResumeOptimizeDTO buildResumeOptimizeDTO(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        ResumeOptimizeDTO dto = new ResumeOptimizeDTO();
        if (params.get("jobId") != null) {
            dto.setJobId(String.valueOf(params.get("jobId")));
        }
        if (params.get("target") != null) {
            dto.setTarget(String.valueOf(params.get("target")));
        }
        return dto;
    }

    private ResumeMatchDTO buildResumeMatchDTO(String bizId, Map<String, Object> params) {
        String resumeId;
        String jobId;
        if (bizId.contains(":")) {
            String[] parts = bizId.split(":", 2);
            resumeId = parts[0];
            jobId = parts[1];
        } else if (params != null && params.get("jobId") != null) {
            resumeId = bizId;
            jobId = String.valueOf(params.get("jobId"));
        } else if (params != null && params.get("resumeId") != null) {
            resumeId = String.valueOf(params.get("resumeId"));
            jobId = bizId;
        } else {
            resumeId = bizId;
            jobId = null;
        }
        if (!StringUtils.hasText(jobId)) {
            throw new ParamInvalidException("岗位匹配分析缺少目标职位ID");
        }
        ResumeMatchDTO dto = new ResumeMatchDTO();
        dto.setResumeId(resumeId);
        dto.setJobId(jobId);
        return dto;
    }

    private void handleSuccess(String taskId, Object resultObj) {
        String resultJson = null;
        if (resultObj != null) {
            try {
                resultJson = objectMapper.writeValueAsString(resultObj);
            } catch (JsonProcessingException e) {
                log.warn("[method=handleSuccess] 序列化业务结果失败 taskId={}", taskId, e);
            }
        }

        int updated = taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                .eq(SysAsyncTask::getId, taskId)
                // ★ 只允许「非终态 → SUCCESS」：用户取消/超时自愈已经把状态改成 FAILED，
                //   这里再无条件 update 会把已取消的任务“复活”成成功。
                .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                .set(SysAsyncTask::getStatus, AsyncTaskStatus.SUCCESS)
                .set(SysAsyncTask::getProgress, 100)
                .set(SysAsyncTask::getCurrentStage, "COMPLETED")
                .set(SysAsyncTask::getResultJson, resultJson)
                .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));
        if (updated == 0) {
            log.info("[method=handleSuccess] 任务已是终态，跳过成功写入 taskId={}", taskId);
            return;
        }

        broadcaster.broadcast(taskId, new AsyncTaskEventVO()
                .setTaskId(taskId)
                .setStatus(AsyncTaskStatus.SUCCESS)
                .setStage("COMPLETED")
                .setProgress(100)
                .setLog("任务已顺利完成")
                .setResult(resultObj));
        syncUserAiTaskSuccess(taskId, resultJson);
    }

    private void handleFailure(String taskId, String errorMsg, Exception e) {
        log.warn("[method=handleFailure] 异步任务执行失败 taskId={} message={}", taskId, errorMsg);

        int updated = taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                .eq(SysAsyncTask::getId, taskId)
                // 与 handleSuccess 同理：任务若已被取消/超时自愈置为终态，不能再覆盖
                .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                .set(SysAsyncTask::getStatus, AsyncTaskStatus.FAILED)
                .set(SysAsyncTask::getProgress, 100)
                .set(SysAsyncTask::getCurrentStage, "FAILED")
                .set(SysAsyncTask::getErrorMsg, errorMsg)
                .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));
        if (updated == 0) {
            log.info("[method=handleFailure] 任务已是终态，跳过失败写入 taskId={}", taskId);
            return;
        }

        broadcaster.broadcast(taskId, new AsyncTaskEventVO()
                .setTaskId(taskId)
                .setStatus(AsyncTaskStatus.FAILED)
                .setStage("FAILED")
                .setProgress(100)
                .setLog("任务执行失败: " + errorMsg)
                .setErrorMsg(errorMsg));
        syncUserAiTaskFailure(taskId, errorMsg);
    }

    private void updateStage(String taskId, String stage, Integer progress, String logMessage) {
        if (isCancelled(taskId)) {
            throw new TaskCancelledException();
        }
        taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                .eq(SysAsyncTask::getId, taskId)
                .in(SysAsyncTask::getStatus, AsyncTaskStatus.PENDING, AsyncTaskStatus.RUNNING)
                .set(SysAsyncTask::getStatus, AsyncTaskStatus.RUNNING)
                .set(SysAsyncTask::getCurrentStage, stage)
                .set(SysAsyncTask::getProgress, progress)
                .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));

        broadcaster.broadcast(taskId, new AsyncTaskEventVO()
                .setTaskId(taskId)
                .setStatus(AsyncTaskStatus.RUNNING)
                .setStage(stage)
                .setProgress(progress)
                .setLog(logMessage));
    }

    private boolean isCancelled(String taskId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey("mf:task:cancel:" + taskId));
        } catch (Exception e) {
            // Redis 抖动时按「未取消」处理：真正的兜底是 handleSuccess 的终态条件更新
            log.debug("[method=isCancelled] 读取取消标记失败，按未取消处理 taskId={}", taskId, e);
            return false;
        }
    }

    /** 内部信号：任务已被用户取消，用于中断后续阶段。 */
    private static class TaskCancelledException extends RuntimeException {
        TaskCancelledException() {
            super("任务已被用户取消");
        }
    }

    private void syncUserAiTaskStart(String taskId, Long userId, String taskType, String bizId) {
        String key = (taskType != null ? taskType.toLowerCase().replace('_', '-') : "general") + ":" + bizId;
        String type = resolveTaskTypeGroup(taskType);
        String title = resolveTaskTitle(taskType);
        String route = resolveTargetRoute(taskType, bizId);
        try {
            userAiTaskService.recordTaskStart(taskId, userId, key, type, title, route);
        } catch (Exception e) {
            log.warn("[method=syncUserAiTaskStart] 同步慢任务启动状态异常 taskId={}", taskId, e);
        }
    }

    private void syncUserAiTaskSuccess(String taskId, String resultJson) {
        SysAsyncTask task = taskMapper.selectById(taskId);
        int elapsed = task != null && task.getCreatedAt() != null
                ? (int) Duration.between(task.getCreatedAt(), LocalDateTime.now()).toSeconds()
                : 0;
        try {
            userAiTaskService.recordTaskSuccess(taskId, resultJson, elapsed);
        } catch (Exception e) {
            log.warn("[method=syncUserAiTaskSuccess] 同步慢任务成功状态异常 taskId={}", taskId, e);
        }
    }

    private void syncUserAiTaskFailure(String taskId, String errorMsg) {
        SysAsyncTask task = taskMapper.selectById(taskId);
        int elapsed = task != null && task.getCreatedAt() != null
                ? (int) Duration.between(task.getCreatedAt(), LocalDateTime.now()).toSeconds()
                : 0;
        try {
            userAiTaskService.recordTaskFailure(taskId, errorMsg, elapsed);
        } catch (Exception e) {
            log.warn("[method=syncUserAiTaskFailure] 同步慢任务失败状态异常 taskId={}", taskId, e);
        }
    }

    private String resolveTaskTypeGroup(String taskType) {
        if (taskType == null) return "general";
        if (taskType.startsWith("RESUME")) return "resume";
        if (taskType.startsWith("JOB")) return "match";
        if (taskType.startsWith("INTERVIEW")) return "interview";
        return "general";
    }

    private String resolveTaskTitle(String taskType) {
        if (taskType == null) return "AI 后台长任务";
        return switch (taskType) {
            case "RESUME_OPTIMIZE" -> "简历 AI 深度优化";
            case "JOB_MATCH" -> "岗位匹配度分析";
            case "INTERVIEW_GENERATE" -> "面试出题与考卷生成";
            case "INTERVIEW_REPORT" -> "面试复盘与评估报告生成";
            default -> "AI 慢任务: " + taskType;
        };
    }

    private String resolveTargetRoute(String taskType, String bizId) {
        if (taskType == null || bizId == null) return null;
        return switch (taskType) {
            case "RESUME_OPTIMIZE" -> "/resumes/" + bizId;
            case "JOB_MATCH" -> "/jobs/" + bizId;
            case "INTERVIEW_GENERATE" -> "/interviews/" + bizId;
            case "INTERVIEW_REPORT" -> "/interviews/" + bizId + "/report";
            default -> null;
        };
    }
}
