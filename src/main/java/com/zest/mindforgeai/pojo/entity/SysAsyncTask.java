package com.zest.mindforgeai.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 全局 AI 异步慢任务表实体。
 *
 * @author crx
 * @since 2026-11-20
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("sys_async_task")
@Schema(description = "全局AI异步慢任务实体")
public class SysAsyncTask implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.INPUT)
    @Schema(description = "任务ID")
    private String id;

    @Schema(description = "所属用户ID")
    private Long userId;

    @Schema(description = "任务类型：RESUME_OPTIMIZE | JOB_MATCH | INTERVIEW_GENERATE | INTERVIEW_REPORT")
    private String taskType;

    @Schema(description = "关联主业务ID (如 resume_id / job_id / interview_id)")
    private String bizId;

    @Schema(description = "任务状态：PENDING | RUNNING | SUCCESS | FAILED")
    private String status;

    @Schema(description = "进度百分比 (0-100)")
    private Integer progress;

    @Schema(description = "当前阶段标识 (如 PARSE / AUDIT / REWRITE 等)")
    private String currentStage;

    @Schema(description = "任务成功时的业务结果 JSON")
    private String resultJson;

    @Schema(description = "失败异常信息")
    private String errorMsg;

    @Schema(description = "创建时间")
    private LocalDateTime createdAt;

    @Schema(description = "更新时间")
    private LocalDateTime updatedAt;
}
