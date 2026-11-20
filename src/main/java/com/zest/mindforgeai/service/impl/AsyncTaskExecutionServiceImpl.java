package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.AsyncTaskStatus;
import com.zest.mindforgeai.common.constant.AsyncTaskType;
import com.zest.mindforgeai.common.context.TraceIdHolder;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.exception.ParamInvalidException;
import com.zest.mindforgeai.mapper.SysAsyncTaskMapper;
import com.zest.mindforgeai.pojo.dto.ResumeMatchDTO;
import com.zest.mindforgeai.pojo.dto.ResumeOptimizeDTO;
import com.zest.mindforgeai.pojo.entity.SysAsyncTask;
import com.zest.mindforgeai.pojo.vo.AsyncTaskEventVO;
import com.zest.mindforgeai.service.AsyncTaskBroadcaster;
import com.zest.mindforgeai.service.AsyncTaskExecutionService;
import com.zest.mindforgeai.service.InterviewService;
import com.zest.mindforgeai.service.ResumeJobAnalysisService;
import com.zest.mindforgeai.service.ResumeService;
import com.zest.mindforgeai.service.UserAiTaskService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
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

    public AsyncTaskExecutionServiceImpl(SysAsyncTaskMapper taskMapper,
                                         ResumeService resumeService,
                                         ResumeJobAnalysisService analysisService,
                                         InterviewService interviewService,
                                         AsyncTaskBroadcaster broadcaster,
                                         UserAiTaskService userAiTaskService,
                                         ObjectMapper objectMapper) {
        this.taskMapper = taskMapper;
        this.resumeService = resumeService;
        this.analysisService = analysisService;
        this.interviewService = interviewService;
        this.broadcaster = broadcaster;
        this.userAiTaskService = userAiTaskService;
        this.objectMapper = objectMapper;
    }

    @Override
    @Async("aiTaskExecutor")
    public void execute(String taskId,
                        Long userId,
                        String username,
                        String taskType,
                        String bizId,
                        Map<String, Object> params,
                        SecurityContext securityContext,
                        String traceId) {
        SecurityContextHolder.setContext(securityContext);
        TraceIdHolder.set(traceId);
        log.info("[method=execute] 异步任务开始执行 taskId={} userId={} taskType={} bizId={}",
                taskId, userId, taskType, bizId);
        syncUserAiTaskStart(taskId, userId, taskType, bizId);

        try {
            updateStage(taskId, "PREPARING", 10, "任务已启动，正在准备运行环境...");
            Object resultObj = dispatchBusiness(taskType, bizId, params, taskId);
            handleSuccess(taskId, resultObj);
            log.info("[method=execute] 异步任务执行成功 taskId={} taskType={}", taskId, taskType);
        } catch (BizException e) {
            handleFailure(taskId, e.getMessage(), e);
        } catch (Exception e) {
            log.error("[method=execute] 异步任务执行未知异常 taskId={} taskType={}", taskId, taskType, e);
            handleFailure(taskId, "系统内部异常，请稍后重试", e);
        } finally {
            broadcaster.complete(taskId);
            SecurityContextHolder.clearContext();
            TraceIdHolder.clear();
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

        taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                .eq(SysAsyncTask::getId, taskId)
                .set(SysAsyncTask::getStatus, AsyncTaskStatus.SUCCESS)
                .set(SysAsyncTask::getProgress, 100)
                .set(SysAsyncTask::getCurrentStage, "COMPLETED")
                .set(SysAsyncTask::getResultJson, resultJson)
                .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));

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

        taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                .eq(SysAsyncTask::getId, taskId)
                .set(SysAsyncTask::getStatus, AsyncTaskStatus.FAILED)
                .set(SysAsyncTask::getProgress, 100)
                .set(SysAsyncTask::getCurrentStage, "FAILED")
                .set(SysAsyncTask::getErrorMsg, errorMsg)
                .set(SysAsyncTask::getUpdatedAt, LocalDateTime.now()));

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
        taskMapper.update(null, Wrappers.<SysAsyncTask>lambdaUpdate()
                .eq(SysAsyncTask::getId, taskId)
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
