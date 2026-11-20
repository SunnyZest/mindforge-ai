package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Map;

/**
 * 异步慢任务提交请求。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "异步慢任务提交请求")
@Data
public class TaskSubmitDTO {

    @Schema(description = "任务类型：RESUME_OPTIMIZE | JOB_MATCH | INTERVIEW_GENERATE | INTERVIEW_REPORT", example = "RESUME_OPTIMIZE")
    @NotBlank(message = "任务类型不能为空")
    private String taskType;

    @Schema(description = "关联主业务ID (如 resume_id / job_id / interview_id)", example = "1002")
    @NotBlank(message = "业务ID不能为空")
    private String bizId;

    @Schema(description = "任务扩展参数（JSON 对象）")
    private Map<String, Object> params;
}
