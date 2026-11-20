package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 异步任务 SSE 实时推演事件。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "异步任务 SSE 推演事件")
@Data
@Accessors(chain = true)
public class AsyncTaskEventVO {

    @Schema(description = "任务ID")
    private String taskId;

    @Schema(description = "任务状态：PENDING | RUNNING | SUCCESS | FAILED")
    private String status;

    @Schema(description = "当前阶段：PREPARING | INVOKING_AI | COMPLETED | FAILED 等")
    private String stage;

    @Schema(description = "进度百分比 (0-100)")
    private Integer progress;

    @Schema(description = "可读推演日志或当前提示话术")
    private String log;

    @Schema(description = "成功时的业务结果对象")
    private Object result;

    @Schema(description = "失败异常信息")
    private String errorMsg;
}
