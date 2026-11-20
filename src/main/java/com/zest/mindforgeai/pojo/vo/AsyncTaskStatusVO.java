package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 单任务状态轮询出参。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "异步任务状态与结果")
@Data
@Accessors(chain = true)
public class AsyncTaskStatusVO {

    @Schema(description = "任务ID")
    private String taskId;

    @Schema(description = "任务类型")
    private String taskType;

    @Schema(description = "关联业务ID")
    private String bizId;

    @Schema(description = "任务状态：PENDING | RUNNING | SUCCESS | FAILED")
    private String status;

    @Schema(description = "进度百分比 (0-100)")
    private Integer progress;

    @Schema(description = "当前阶段标识")
    private String currentStage;

    @Schema(description = "任务成功时的业务结果对象（解析后的完整业务 VO，前端拿取直接渲染）")
    private Object result;

    @Schema(description = "失败异常信息")
    private String errorMsg;

    @Schema(description = "创建时间")
    private LocalDateTime createdAt;

    @Schema(description = "更新时间")
    private LocalDateTime updatedAt;
}
