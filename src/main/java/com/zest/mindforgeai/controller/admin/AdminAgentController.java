package com.zest.mindforgeai.controller.admin;

import com.zest.mindforgeai.client.ai.agent.dto.AgentRuntimeStatusResponse;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestRequest;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestResponse;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverRequest;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverResponse;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.dto.AgentSkillCreateDTO;
import com.zest.mindforgeai.pojo.dto.AgentSkillUpdateDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolCreateDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolTestDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolUpdateDTO;
import com.zest.mindforgeai.pojo.dto.McpDiscoverDTO;
import com.zest.mindforgeai.pojo.dto.McpImportDTO;
import com.zest.mindforgeai.pojo.vo.AgentSkillVO;
import com.zest.mindforgeai.pojo.vo.AgentToolVO;
import com.zest.mindforgeai.service.AdminAgentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端：Agent 工具箱（内置 / 自定义 HTTP / MCP Server）与渐进式领域技能（Skills）管理。
 *
 * @author crx
 * @since 2026-11-18
 */
@Tag(name = "管理端-Agent 工具与技能管理")
@RestController
@RequestMapping("/admin/agent")
public class AdminAgentController {

    private final AdminAgentService adminAgentService;

    public AdminAgentController(AdminAgentService adminAgentService) {
        this.adminAgentService = adminAgentService;
    }

    // ---------- 运行态同步快照与手动热刷新 ----------

    @Operation(summary = "查询 AI 引擎当前内存加载的 Agent 工具/技能状态快照")
    @GetMapping("/status")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentRuntimeStatusResponse> runtimeStatus() {
        return Result.success(adminAgentService.getRuntimeStatus());
    }

    @Operation(summary = "立即将数据库最新 Agent 工具与技能同步到 AI 引擎内存")
    @PostMapping("/refresh")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentRuntimeStatusResponse> refreshRuntime() {
        return Result.success(adminAgentService.refreshRuntimeConfig());
    }

    // ---------- 工具箱管理 ----------

    @Operation(summary = "查询 Agent 工具列表")
    @GetMapping("/tools")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<List<AgentToolVO>> listTools(
            @RequestParam(required = false) String toolType,
            @RequestParam(required = false) Integer status) {
        return Result.success(adminAgentService.listTools(toolType, status));
    }

    @Operation(summary = "新增自定义 HTTP / MCP 工具")
    @PostMapping("/tools")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentToolVO> createTool(@Valid @RequestBody AgentToolCreateDTO dto) {
        return Result.success(adminAgentService.createTool(dto));
    }

    @Operation(summary = "修改 Agent 工具配置或启停状态")
    @PutMapping("/tools/{id}")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentToolVO> updateTool(@PathVariable Long id,
                                          @Valid @RequestBody AgentToolUpdateDTO dto) {
        return Result.success(adminAgentService.updateTool(id, dto));
    }

    @Operation(summary = "删除自定义工具（系统内置工具拒绝删除）")
    @DeleteMapping("/tools/{id}")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<Void> deleteTool(@PathVariable Long id) {
        adminAgentService.deleteTool(id);
        return Result.success();
    }

    @Operation(summary = "在线试运行单个工具（验证连通性与返回内容）")
    @PostMapping("/tools/{id}/test")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentToolTestResponse> testTool(
            @PathVariable Long id,
            @RequestBody(required = false) AgentToolTestDTO dto) {
        return Result.success(adminAgentService.testTool(id, dto));
    }

    // ---------- MCP Server 探测与一键导入 ----------

    @Operation(summary = "探测外部 MCP Server 暴露的工具列表")
    @PostMapping("/mcp/discover")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<McpDiscoverResponse> discoverMcp(@Valid @RequestBody McpDiscoverDTO dto) {
        return Result.success(adminAgentService.discoverMcpTools(dto));
    }

    @Operation(summary = "批量导入外部 MCP 工具到工具箱")
    @PostMapping("/mcp/import")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<List<AgentToolVO>> importMcp(@Valid @RequestBody McpImportDTO dto) {
        return Result.success(adminAgentService.importMcpTools(dto));
    }

    // ---------- 渐进式领域技能（Skills）管理 ----------

    @Operation(summary = "查询 Agent 领域技能列表")
    @GetMapping("/skills")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<List<AgentSkillVO>> listSkills(@RequestParam(required = false) Integer status) {
        return Result.success(adminAgentService.listSkills(status));
    }

    @Operation(summary = "新增 Agent 领域技能")
    @PostMapping("/skills")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentSkillVO> createSkill(@Valid @RequestBody AgentSkillCreateDTO dto) {
        return Result.success(adminAgentService.createSkill(dto));
    }

    @Operation(summary = "修改 Agent 领域技能或启停状态")
    @PutMapping("/skills/{id}")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<AgentSkillVO> updateSkill(@PathVariable Long id,
                                            @Valid @RequestBody AgentSkillUpdateDTO dto) {
        return Result.success(adminAgentService.updateSkill(id, dto));
    }

    @Operation(summary = "删除自定义技能（系统内置技能拒绝删除）")
    @DeleteMapping("/skills/{id}")
    @PreAuthorize("hasAuthority('admin:agent:manage')")
    public Result<Void> deleteSkill(@PathVariable Long id) {
        adminAgentService.deleteSkill(id);
        return Result.success();
    }
}
