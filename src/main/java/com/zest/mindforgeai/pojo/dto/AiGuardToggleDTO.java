package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理端切换 AI 紧急停用开关。
 *
 * @author crx
 * @since 2026-12-10
 */
@Data
@Schema(description = "切换 AI 紧急停用开关")
public class AiGuardToggleDTO {

    @Schema(description = "true = 暂停所有 AI 调用；false = 恢复")
    @NotNull(message = "enabled 不能为空")
    private Boolean enabled;

    @Schema(description = "操作原因（写审计）")
    @Size(max = 200, message = "原因最长 200 个字符")
    private String reason;
}