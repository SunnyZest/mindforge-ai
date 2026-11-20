package com.zest.mindforgeai.service;

import com.zest.mindforgeai.pojo.dto.UserAiTaskCreateDTO;
import com.zest.mindforgeai.pojo.dto.UserAiTaskUpdateDTO;
import com.zest.mindforgeai.pojo.vo.UserAiTaskVO;

import java.util.List;

/**
 * 用户全局后台 AI 慢任务服务。
 *
 * @author crx
 * @since 2026-11-20
 */
public interface UserAiTaskService {

    /**
     * 拉取最近慢任务：返回当前用户 RUNNING 的任务以及最近 24 小时内已完成（SUCCESS / FAILED）的前 10 条任务。
     */
    List<UserAiTaskVO> getActiveTasks();

    /**
     * 创建或登记慢任务（支持 task_key 幂等防重复）。
     */
    UserAiTaskVO createTask(UserAiTaskCreateDTO dto);

    /**
     * 更新慢任务状态及结果。
     */
    UserAiTaskVO updateTask(String id, UserAiTaskUpdateDTO dto);

    /**
     * 删除指定慢任务记录。
     */
    void deleteTask(String id);

    /**
     * 后台异步执行器启动慢任务打点记录。
     */
    void recordTaskStart(String taskId, Long userId, String taskKey, String taskType, String title, String targetRoute);

    /**
     * 后台异步执行器慢任务成功终态打点。
     */
    void recordTaskSuccess(String taskId, String resultJson, int elapsedSeconds);

    /**
     * 后台异步执行器慢任务失败终态打点。
     */
    void recordTaskFailure(String taskId, String errorMessage, int elapsedSeconds);
}
