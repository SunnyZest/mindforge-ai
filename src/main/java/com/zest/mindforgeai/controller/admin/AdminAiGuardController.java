package com.zest.mindforgeai.controller.admin;

import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.pojo.dto.AiGuardToggleDTO;
import com.zest.mindforgeai.pojo.vo.AiGuardStatusVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import com.zest.mindforgeai.service.AuditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端 AI 成本防护：查看预算、紧急停用/恢复。
 * <p>
 * 这是「发现刷量后的止血按钮」—— 没有它，运维只能改配置重启，
 * 而重启窗口里攻击仍在继续烧钱。
 *
 * @author crx
 * @since 2026-12-10
 */
@Slf4j
@Tag(name = "管理端-AI 成本防护")
@RestController
@RequestMapping("/admin/ai/guard")
public class AdminAiGuardController {

    private final AbuseGuardService abuseGuardService;
    private final AuditService auditService;

    public AdminAiGuardController(AbuseGuardService abuseGuardService,
                                  AuditService auditService) {
        this.abuseGuardService = abuseGuardService;
        this.auditService = auditService;
    }

    @Operation(summary = "查看 AI 成本防护状态（预算用量、kill switch、Redis 模式）")
    @GetMapping("/status")
    @PreAuthorize("hasAuthority('admin:ai:manage')")
    public Result<AiGuardStatusVO> status() {
        return Result.success(abuseGuardService.status());
    }

    @Operation(summary = "紧急停用 / 恢复所有 AI 调用")
    @PostMapping("/kill-switch")
    @PreAuthorize("hasAuthority('admin:ai:manage')")
    public Result<AiGuardStatusVO> toggle(@Valid @RequestBody AiGuardToggleDTO dto) {
        boolean enabled = Boolean.TRUE.equals(dto.getEnabled());
        abuseGuardService.setKillSwitch(enabled, dto.getReason());

        auditService.recordSuccess("AI_GUARD_KILL_SWITCH", "AI_GUARD", "global",
                Map.of("enabled", enabled,
                        "reason", dto.getReason() == null ? "" : dto.getReason()));
        log.warn("管理端切换 AI kill switch enabled={} reason={}", enabled, dto.getReason());
        return Result.success(abuseGuardService.status());
    }
}