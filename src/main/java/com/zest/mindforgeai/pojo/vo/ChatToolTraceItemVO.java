package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 前端 packages/shared 中的 ChatToolTraceItem 强类型契约。
 *
 * @author crx
 * @since 2026-11-20
 */
@Schema(description = "前端对齐的工具调用轨迹项")
@Data
@Accessors(chain = true)
public class ChatToolTraceItemVO {

    @Schema(description = "调用的工具唯一英文标识 (如 query_knowledge_base, match_job)")
    private String name;

    @Schema(description = "前端展示的友好名称 (如 企业智库检索, 职位JD对齐)")
    private String displayName;

    @Schema(description = "执行状态: running / success / failed")
    private String status;

    @Schema(description = "入参轻量摘要(建议截断至 200 字以内)")
    private String input;

    @Schema(description = "出参轻量摘要(建议截断至 300 字以内，严禁存全文)")
    private String outputSummary;

    @Schema(description = "执行耗时(毫秒)")
    private Integer costMs;

    public String getToolName() {
        return name;
    }

    public String getSummary() {
        return outputSummary;
    }

    public Integer getDurationMs() {
        return costMs;
    }
}
