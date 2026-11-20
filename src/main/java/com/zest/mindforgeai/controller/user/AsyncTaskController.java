package com.zest.mindforgeai.controller.user;

import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.dto.TaskSubmitDTO;
import com.zest.mindforgeai.pojo.vo.AsyncTaskStatusVO;
import com.zest.mindforgeai.pojo.vo.AsyncTaskVO;
import com.zest.mindforgeai.pojo.vo.TaskSubmitResultVO;
import com.zest.mindforgeai.service.AsyncTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 全局异步慢任务控制器。
 * <p>
 * 契约规范：
 * 1. 控制器仅负责接收请求、校验入参、调用 Service 与信封统一包装；
 * 2. 严禁侵入业务逻辑，严禁直接访问数据库与暴露 Entity。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Tag(name = "全局异步长任务中心")
@RestController
@RequestMapping("/app/tasks")
public class AsyncTaskController {

    private final AsyncTaskService asyncTaskService;

    public AsyncTaskController(AsyncTaskService asyncTaskService) {
        this.asyncTaskService = asyncTaskService;
    }

    @Operation(summary = "异步提交慢任务（非阻塞立即返回）")
    @PostMapping("/submit")
    public Result<TaskSubmitResultVO> submitTask(@Valid @RequestBody TaskSubmitDTO dto) {
        TaskSubmitResultVO vo = asyncTaskService.submitTask(dto);
        return Result.success(vo);
    }

    @Operation(summary = "查询活跃/未完结的任务（支持页面自动重连）")
    @GetMapping("/active")
    public Result<AsyncTaskVO> getActiveTask(@RequestParam(required = false) String taskType,
                                            @RequestParam(required = false) String bizId) {
        AsyncTaskVO vo = asyncTaskService.getActiveTask(taskType, bizId);
        return Result.success(vo);
    }

    @Operation(summary = "单任务状态轮询（终态直带完整业务结果 VO）")
    @GetMapping("/{taskId}/status")
    public Result<AsyncTaskStatusVO> getTaskStatus(@PathVariable String taskId) {
        AsyncTaskStatusVO vo = asyncTaskService.getTaskStatus(taskId);
        return Result.success(vo);
    }

    @Operation(summary = "查询最近任务列表（供全局任务中心面板查看）")
    @GetMapping("/recent")
    public Result<List<AsyncTaskVO>> listRecentTasks(@RequestParam(defaultValue = "10") int limit) {
        List<AsyncTaskVO> list = asyncTaskService.listRecentTasks(limit);
        return Result.success(list);
    }

    @Operation(summary = "主动取消进行中的任务")
    @PostMapping("/{taskId}/cancel")
    public Result<AsyncTaskStatusVO> cancelTask(@PathVariable String taskId) {
        AsyncTaskStatusVO vo = asyncTaskService.cancelTask(taskId);
        return Result.success(vo);
    }

    @Operation(summary = "SSE 实时推演事件流订阅")
    @GetMapping(value = "/{taskId}/stream", produces = {MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.ALL_VALUE})
    public SseEmitter subscribeTaskStream(@PathVariable String taskId, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return asyncTaskService.subscribeTaskStream(taskId);
    }
}
