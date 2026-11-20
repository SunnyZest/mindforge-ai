package com.zest.mindforgeai.service;

import com.zest.mindforgeai.pojo.dto.TaskSubmitDTO;
import com.zest.mindforgeai.pojo.vo.AsyncTaskStatusVO;
import com.zest.mindforgeai.pojo.vo.AsyncTaskVO;
import com.zest.mindforgeai.pojo.vo.TaskSubmitResultVO;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 全局异步慢任务服务接口。
 *
 * @author crx
 * @since 2026-11-20
 */
public interface AsyncTaskService {

    /**
     * 提交异步长任务（非阻塞立即返回）。
     *
     * @param dto 任务提交入参
     * @return 任务提交结果（含 taskId, status, estimatedSeconds）
     */
    TaskSubmitResultVO submitTask(TaskSubmitDTO dto);

    /**
     * 查询活跃/未完结的任务（PENDING 或 RUNNING）。
     *
     * @param taskType 任务类型
     * @param bizId    关联业务 ID
     * @return 活跃任务详情，若无则返回 null
     */
    AsyncTaskVO getActiveTask(String taskType, String bizId);

    /**
     * 查询单个任务的最新状态与完整结果。
     *
     * @param taskId 任务 ID
     * @return 任务状态及业务结果 VO
     */
    AsyncTaskStatusVO getTaskStatus(String taskId);

    /**
     * 订阅任务的 SSE 实时事件流。
     *
     * @param taskId 任务 ID
     * @return SseEmitter 实例
     */
    SseEmitter subscribeTaskStream(String taskId);
}
