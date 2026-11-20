package com.zest.mindforgeai.pojo.vo;

import com.zest.mindforgeai.pojo.entity.SysAsyncTask;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 活跃任务详情 VO。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "活跃异步任务详情")
@Data
@Accessors(chain = true)
public class AsyncTaskVO {

    @Schema(description = "任务ID")
    private String taskId;

    @Schema(description = "任务类型")
    private String taskType;

    @Schema(description = "关联业务ID")
    private String bizId;

    @Schema(description = "任务状态：PENDING | RUNNING")
    private String status;

    @Schema(description = "进度百分比 (0-100)")
    private Integer progress;

    @Schema(description = "当前阶段标识")
    private String currentStage;

    @Schema(description = "创建时间")
    private LocalDateTime createdAt;

    @Schema(description = "更新时间")
    private LocalDateTime updatedAt;

    public static AsyncTaskVO fromEntity(SysAsyncTask task) {
        if (task == null) {
            return null;
        }
        return new AsyncTaskVO()
                .setTaskId(task.getId())
                .setTaskType(task.getTaskType())
                .setBizId(task.getBizId())
                .setStatus(task.getStatus())
                .setProgress(task.getProgress())
                .setCurrentStage(task.getCurrentStage())
                .setCreatedAt(task.getCreatedAt())
                .setUpdatedAt(task.getUpdatedAt());
    }
}
