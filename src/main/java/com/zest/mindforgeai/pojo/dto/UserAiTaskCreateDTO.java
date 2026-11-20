package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 创建/注册用户后台 AI 慢任务 DTO。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "创建用户后台慢任务入参")
@Data
public class UserAiTaskCreateDTO {

    @Schema(description = "可选自定义任务ID (UUID)")
    private String id;

    @Schema(description = "业务去重唯一键 (如 resume-optimize:12, job-match:12:34)", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "taskKey 不能为空")
    private String taskKey;

    @Schema(description = "任务类型: resume / match / interview / general", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "taskType 不能为空")
    private String taskType;

    @Schema(description = "任务展示标题 (如 简历 AI 深度优化（个人总结）)", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "title 不能为空")
    private String title;

    @Schema(description = "前端跳转目标路由 (如 /resumes/12)")
    private String targetRoute;

    @Schema(description = "初始耗时秒数")
    private Integer elapsedSeconds;
}
