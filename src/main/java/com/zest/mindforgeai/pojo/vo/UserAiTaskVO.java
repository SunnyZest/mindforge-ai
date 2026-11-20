package com.zest.mindforgeai.pojo.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.pojo.entity.UserAiTask;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 用户全局后台 AI 慢任务展示对象。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "用户全局后台 AI 慢任务详情")
@Data
@Accessors(chain = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class UserAiTaskVO {

    @Schema(description = "任务ID (UUID)")
    private String id;

    @Schema(description = "所属用户ID")
    private Long userId;

    @Schema(description = "业务去重唯一键 (如 resume-optimize:12, job-match:12:34)")
    private String taskKey;

    @Schema(description = "任务类型: resume / match / interview / general")
    private String taskType;

    @Schema(description = "任务展示标题")
    private String title;

    @Schema(description = "前端跳转目标路由 (如 /resumes/12)")
    private String targetRoute;

    @Schema(description = "状态: RUNNING / SUCCESS / FAILED")
    private String status;

    @Schema(description = "耗时秒数")
    private Integer elapsedSeconds;

    @Schema(description = "结构化结果对象")
    private Object result;

    @Schema(description = "任务结果数据原始 JSON (仅在 SUCCESS 时有值)")
    private String resultJson;

    @Schema(description = "失败错误信息")
    private String errorMessage;

    @Schema(description = "启动时间")
    private LocalDateTime createdAt;

    @Schema(description = "完成时间")
    private LocalDateTime finishedAt;

    public static UserAiTaskVO fromEntity(UserAiTask entity, ObjectMapper objectMapper) {
        if (entity == null) {
            return null;
        }
        UserAiTaskVO vo = new UserAiTaskVO()
                .setId(entity.getId())
                .setUserId(entity.getUserId())
                .setTaskKey(entity.getTaskKey())
                .setTaskType(entity.getTaskType())
                .setTitle(entity.getTitle())
                .setTargetRoute(entity.getTargetRoute())
                .setStatus(entity.getStatus())
                .setElapsedSeconds(entity.getElapsedSeconds() != null ? entity.getElapsedSeconds() : 0)
                .setResultJson(entity.getResultJson())
                .setErrorMessage(entity.getErrorMessage())
                .setCreatedAt(entity.getCreatedAt())
                .setFinishedAt(entity.getFinishedAt());

        if (StringUtils.hasText(entity.getResultJson()) && objectMapper != null) {
            try {
                vo.setResult(objectMapper.readTree(entity.getResultJson()));
            } catch (Exception ignore) {
                vo.setResult(entity.getResultJson());
            }
        }
        return vo;
    }
}
