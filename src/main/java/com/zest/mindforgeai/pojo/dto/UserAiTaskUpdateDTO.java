package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 更新用户后台 AI 慢任务状态 DTO。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "更新用户后台慢任务入参")
@Data
public class UserAiTaskUpdateDTO {

    @Schema(description = "状态: RUNNING / SUCCESS / FAILED")
    private String status;

    @Schema(description = "耗时秒数")
    private Integer elapsedSeconds;

    @Schema(description = "结果 JSON 字符串")
    private String resultJson;

    @Schema(description = "结果 Object 对象（若传入则自动序列化为 resultJson）")
    private Object result;

    @Schema(description = "失败错误信息")
    private String errorMessage;
}
