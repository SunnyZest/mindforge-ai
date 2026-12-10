package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.UserAiTaskMapper;
import com.zest.mindforgeai.pojo.dto.UserAiTaskCreateDTO;
import com.zest.mindforgeai.pojo.dto.UserAiTaskUpdateDTO;
import com.zest.mindforgeai.pojo.entity.UserAiTask;
import com.zest.mindforgeai.pojo.vo.UserAiTaskVO;
import com.zest.mindforgeai.service.UserAiTaskService;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 用户全局后台 AI 慢任务服务实现。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Service
public class UserAiTaskServiceImpl implements UserAiTaskService {

    private static final String STATUS_RUNNING = "RUNNING";
    private static final String STATUS_SUCCESS = "SUCCESS";
    private static final String STATUS_FAILED = "FAILED";

    private final UserAiTaskMapper taskMapper;
    private final ObjectMapper objectMapper;

    public UserAiTaskServiceImpl(UserAiTaskMapper taskMapper, ObjectMapper objectMapper) {
        this.taskMapper = taskMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<UserAiTaskVO> getActiveTasks() {
        Long userId = SecurityUtils.getUserId();
        log.info("[method=getActiveTasks] 查询用户活跃及近24小时慢任务 userId={}", userId);

        List<UserAiTask> running = taskMapper.selectList(Wrappers.<UserAiTask>lambdaQuery()
                .eq(UserAiTask::getUserId, userId)
                .eq(UserAiTask::getStatus, STATUS_RUNNING)
                .orderByDesc(UserAiTask::getCreatedAt));

        LocalDateTime threshold = LocalDateTime.now().minusHours(24);
        List<UserAiTask> recentFinished = taskMapper.selectList(Wrappers.<UserAiTask>lambdaQuery()
                .eq(UserAiTask::getUserId, userId)
                .in(UserAiTask::getStatus, STATUS_SUCCESS, STATUS_FAILED)
                .and(w -> w.ge(UserAiTask::getFinishedAt, threshold).or().ge(UserAiTask::getCreatedAt, threshold))
                .orderByDesc(UserAiTask::getCreatedAt)
                .last("LIMIT 10"));

        List<UserAiTask> combined = new ArrayList<>(running.size() + recentFinished.size());
        combined.addAll(running);
        combined.addAll(recentFinished);

        return combined.stream()
                .map(entity -> UserAiTaskVO.fromEntity(entity, objectMapper))
                .toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserAiTaskVO createTask(UserAiTaskCreateDTO dto) {
        Long userId = SecurityUtils.getUserId();
        log.info("[method=createTask] 创建/登记用户慢任务 userId={} taskKey={}", userId, dto.getTaskKey());

        UserAiTask runningTask = findRunningTaskByKey(userId, dto.getTaskKey());
        if (runningTask != null) {
            log.info("[method=createTask] 命中已有 RUNNING 慢任务，复用返回 taskId={}", runningTask.getId());
            return UserAiTaskVO.fromEntity(runningTask, objectMapper);
        }

        UserAiTask entity = buildNewTaskEntity(userId, dto);
        taskMapper.insert(entity);
        return UserAiTaskVO.fromEntity(entity, objectMapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserAiTaskVO updateTask(String id, UserAiTaskUpdateDTO dto) {
        Long userId = SecurityUtils.getUserId();
        log.info("[method=updateTask] 更新用户慢任务状态 userId={} taskId={} status={}", userId, id, dto.getStatus());

        UserAiTask task = taskMapper.selectOne(Wrappers.<UserAiTask>lambdaQuery()
                .eq(UserAiTask::getId, id)
                .eq(UserAiTask::getUserId, userId));
        if (task == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND, "慢任务不存在或无权操作");
        }

        applyUpdateProperties(task, dto);
        taskMapper.updateById(task);
        return UserAiTaskVO.fromEntity(task, objectMapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTask(String id) {
        Long userId = SecurityUtils.getUserId();
        log.info("[method=deleteTask] 删除用户慢任务 userId={} taskId={}", userId, id);
        taskMapper.delete(Wrappers.<UserAiTask>lambdaQuery()
                .eq(UserAiTask::getId, id)
                .eq(UserAiTask::getUserId, userId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordTaskStart(String taskId, Long userId, String taskKey,
                                String taskType, String title, String targetRoute) {
        log.info("[method=recordTaskStart] 记录慢任务启动 taskId={} userId={} taskKey={}", taskId, userId, taskKey);
        UserAiTask existing = taskMapper.selectById(taskId);
        if (existing != null) {
            existing.setStatus(STATUS_RUNNING);
            taskMapper.updateById(existing);
            return;
        }

        UserAiTask newTask = new UserAiTask()
                .setId(taskId)
                .setUserId(userId)
                .setTaskKey(truncate(taskKey, 128))
                .setTaskType(truncate(taskType, 32))
                .setTitle(truncate(title, 128))
                .setTargetRoute(truncate(targetRoute, 255))
                .setStatus(STATUS_RUNNING)
                .setElapsedSeconds(0)
                .setCreatedAt(LocalDateTime.now());
        taskMapper.insert(newTask);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordTaskSuccess(String taskId, String resultJson, int elapsedSeconds) {
        log.info("[method=recordTaskSuccess] 记录慢任务成功 taskId={} cost={}s", taskId, elapsedSeconds);
        taskMapper.update(null, Wrappers.<UserAiTask>lambdaUpdate()
                .eq(UserAiTask::getId, taskId)
                .set(UserAiTask::getStatus, STATUS_SUCCESS)
                .set(UserAiTask::getResultJson, resultJson)
                .set(UserAiTask::getElapsedSeconds, elapsedSeconds)
                .set(UserAiTask::getFinishedAt, LocalDateTime.now()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordTaskFailure(String taskId, String errorMessage, int elapsedSeconds) {
        log.warn("[method=recordTaskFailure] 记录慢任务失败 taskId={} msg={}", taskId, errorMessage);
        taskMapper.update(null, Wrappers.<UserAiTask>lambdaUpdate()
                .eq(UserAiTask::getId, taskId)
                .set(UserAiTask::getStatus, STATUS_FAILED)
                .set(UserAiTask::getErrorMessage, truncate(errorMessage, 500))
                .set(UserAiTask::getElapsedSeconds, elapsedSeconds)
                .set(UserAiTask::getFinishedAt, LocalDateTime.now()));
    }

    private UserAiTask findRunningTaskByKey(Long userId, String taskKey) {
        return taskMapper.selectOne(Wrappers.<UserAiTask>lambdaQuery()
                .eq(UserAiTask::getUserId, userId)
                .eq(UserAiTask::getTaskKey, taskKey)
                .eq(UserAiTask::getStatus, STATUS_RUNNING)
                .last("LIMIT 1"));
    }

    private UserAiTask buildNewTaskEntity(Long userId, UserAiTaskCreateDTO dto) {
        String taskId = StringUtils.hasText(dto.getId()) ? dto.getId() : UUID.randomUUID().toString();
        int elapsed = dto.getElapsedSeconds() != null ? Math.max(0, dto.getElapsedSeconds()) : 0;
        return new UserAiTask()
                .setId(taskId)
                .setUserId(userId)
                .setTaskKey(truncate(dto.getTaskKey(), 128))
                .setTaskType(truncate(dto.getTaskType(), 32))
                .setTitle(truncate(dto.getTitle(), 128))
                .setTargetRoute(truncate(dto.getTargetRoute(), 255))
                .setStatus(STATUS_RUNNING)
                .setElapsedSeconds(elapsed)
                .setCreatedAt(LocalDateTime.now());
    }

    private void applyUpdateProperties(UserAiTask task, UserAiTaskUpdateDTO dto) {
        if (StringUtils.hasText(dto.getStatus())) {
            task.setStatus(dto.getStatus());
            if (STATUS_SUCCESS.equalsIgnoreCase(dto.getStatus()) || STATUS_FAILED.equalsIgnoreCase(dto.getStatus())) {
                task.setFinishedAt(LocalDateTime.now());
            }
        }
        if (dto.getElapsedSeconds() != null) {
            task.setElapsedSeconds(Math.max(0, dto.getElapsedSeconds()));
        }
        if (StringUtils.hasText(dto.getResultJson())) {
            task.setResultJson(dto.getResultJson());
        } else if (dto.getResult() != null) {
            try {
                task.setResultJson(objectMapper.writeValueAsString(dto.getResult()));
            } catch (Exception ignore) {
                task.setResultJson(String.valueOf(dto.getResult()));
            }
        }
        if (StringUtils.hasText(dto.getErrorMessage())) {
            task.setErrorMessage(truncate(dto.getErrorMessage(), 500));
        }
    }

    private String truncate(String text, int maxLength) {
        if (!StringUtils.hasText(text)) {
            return text;
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
