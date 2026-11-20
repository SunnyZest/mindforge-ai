package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 异步慢任务提交结果。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "异步慢任务提交响应")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
public class TaskSubmitResultVO {

    @Schema(description = "任务ID")
    private String taskId;

    @Schema(description = "当前任务状态：PENDING | RUNNING")
    private String status;

    @Schema(description = "预计耗时（秒）")
    private Integer estimatedSeconds;
}
