package com.zest.mindforgeai.controller.internal;

import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.vo.AgentRuntimeConfigVO;
import com.zest.mindforgeai.service.InternalAgentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 内部接口：供 Python AI Agent 拉取运行态工具/技能配置，及回调查询当前用户的业务数据。
 * <p>
 * 认证由 {@code InternalTokenFilter} 统一校验 {@code X-Service-Token}。
 *
 * @author crx
 * @since 2026-11-18
 */
@Tag(name = "内部接口-Agent 运行态配置与业务回调（仅 Python AI 服务）")
@RestController
@RequestMapping("/internal/agent")
public class InternalAgentController {

    private final InternalAgentService internalAgentService;

    public InternalAgentController(InternalAgentService internalAgentService) {
        this.internalAgentService = internalAgentService;
    }

    @Operation(summary = "拉取全部启用的 Agent 工具（含解密请求头）与技能")
    @GetMapping("/runtime-config")
    public Result<AgentRuntimeConfigVO> runtimeConfig() {
        return Result.success(internalAgentService.getRuntimeConfig());
    }

    @Operation(summary = "查询指定用户的求职投递看板")
    @GetMapping("/users/{userId}/jobs")
    public Result<List<Map<String, Object>>> queryUserJobs(
            @PathVariable Long userId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) Integer daysAgo,
            @RequestParam(required = false) Integer limit) {
        return Result.success(internalAgentService.queryUserJobs(userId, keyword, stage, daysAgo, limit));
    }

    @Operation(summary = "查询指定用户的单个岗位 JD 详情")
    @GetMapping("/users/{userId}/jobs/{jobId}")
    public Result<Map<String, Object>> getUserJobDetail(
            @PathVariable Long userId,
            @PathVariable Long jobId) {
        return Result.success(internalAgentService.getUserJobDetail(userId, jobId));
    }

    @Operation(summary = "查询指定用户的简历列表与摘要")
    @GetMapping("/users/{userId}/resumes")
    public Result<List<Map<String, Object>>> listUserResumes(
            @PathVariable Long userId,
            @RequestParam(required = false) Integer limit) {
        return Result.success(internalAgentService.listUserResumes(userId, limit));
    }

    @Operation(summary = "查询指定用户的面试错题本统计与薄弱题列表")
    @GetMapping("/users/{userId}/mistakes")
    public Result<Map<String, Object>> getUserMistakes(
            @PathVariable Long userId,
            @RequestParam(required = false) String masteryStatus,
            @RequestParam(required = false) Integer limit) {
        return Result.success(internalAgentService.getUserMistakes(userId, masteryStatus, limit));
    }
}
