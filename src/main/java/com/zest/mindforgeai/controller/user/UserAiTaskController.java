package com.zest.mindforgeai.controller.user;

import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.dto.UserAiTaskCreateDTO;
import com.zest.mindforgeai.pojo.dto.UserAiTaskUpdateDTO;
import com.zest.mindforgeai.pojo.vo.UserAiTaskVO;
import com.zest.mindforgeai.service.UserAiTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户全局后台 AI 慢任务中心控制器。
 * <p>
 * 契约规范：
 * 1. 控制器仅负责接收请求、校验入参、调用 Service 与包装 Result；
 * 2. 严禁侵入业务逻辑，严禁直接访问数据库与暴露 Entity；
 * 3. 映射同时兼容 /api/ai-tasks 与 /api/app/ai-tasks。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Tag(name = "用户全局后台慢任务中心")
@RestController
@RequestMapping({"/app/ai-tasks", "/ai-tasks"})
public class UserAiTaskController {

    private final UserAiTaskService userAiTaskService;

    public UserAiTaskController(UserAiTaskService userAiTaskService) {
        this.userAiTaskService = userAiTaskService;
    }

    @Operation(summary = "拉取最近慢任务（活跃中 + 最近24小时已完成前10条）")
    @GetMapping("/active")
    public Result<List<UserAiTaskVO>> getActiveTasks() {
        List<UserAiTaskVO> list = userAiTaskService.getActiveTasks();
        return Result.success(list);
    }

    @Operation(summary = "创建/登记慢任务")
    @PostMapping
    public Result<UserAiTaskVO> createTask(@Valid @RequestBody UserAiTaskCreateDTO dto) {
        UserAiTaskVO vo = userAiTaskService.createTask(dto);
        return Result.success(vo);
    }

    @Operation(summary = "更新慢任务状态与结果")
    @PutMapping("/{id}")
    public Result<UserAiTaskVO> updateTask(@PathVariable String id,
                                          @Valid @RequestBody UserAiTaskUpdateDTO dto) {
        UserAiTaskVO vo = userAiTaskService.updateTask(id, dto);
        return Result.success(vo);
    }

    @Operation(summary = "删除慢任务记录")
    @DeleteMapping("/{id}")
    public Result<Void> deleteTask(@PathVariable String id) {
        userAiTaskService.deleteTask(id);
        return Result.success();
    }
}
