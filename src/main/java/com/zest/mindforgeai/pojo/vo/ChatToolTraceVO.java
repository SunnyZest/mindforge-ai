package com.zest.mindforgeai.pojo.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.zest.mindforgeai.pojo.entity.ChatMessageToolTrace;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * Agent 单次工具调度轨迹。
 * <p>
 * 契约双向对齐：
 * 1. 对应前端 packages/shared 中的 ChatToolTraceItem（name, displayName, status, input, outputSummary, costMs）；
 * 2. 兼容历史调度字段与已有单测（callId, toolName, durationMs, summary, arguments, step）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "Agent 单次工具调度轨迹")
@Data
@Accessors(chain = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ChatToolTraceVO {

    @Schema(description = "单次调用 ID")
    private String callId;

    @Schema(description = "工具编码")
    private String toolName;

    @Schema(description = "前端对齐工具名称")
    private String name;

    @Schema(description = "展示名称")
    private String displayName;

    @Schema(description = "工具类型：BUILTIN / HTTP_API / MCP_HTTP / SKILL")
    private String toolType;

    @Schema(description = "调用入参字典")
    private Map<String, Object> arguments;

    @Schema(description = "入参轻量摘要")
    private String input;

    @Schema(description = "所属轮次（从 1 开始）")
    private Integer step;

    @Schema(description = "执行状态：running / success / failed / error")
    private String status;

    @Schema(description = "执行耗时（毫秒）")
    private Integer durationMs;

    @Schema(description = "前端对齐耗时（毫秒）")
    private Integer costMs;

    @Schema(description = "执行结果摘要")
    private String summary;

    @Schema(description = "前端对齐出参轻量摘要")
    private String outputSummary;

    public ChatToolTraceVO setToolName(String toolName) {
        this.toolName = toolName;
        if (this.name == null) {
            this.name = toolName;
        }
        return this;
    }

    public ChatToolTraceVO setName(String name) {
        this.name = name;
        if (this.toolName == null) {
            this.toolName = name;
        }
        return this;
    }

    public String getName() {
        return name != null ? name : toolName;
    }

    public String getToolName() {
        return toolName != null ? toolName : name;
    }

    public ChatToolTraceVO setDurationMs(Integer durationMs) {
        this.durationMs = durationMs;
        if (this.costMs == null) {
            this.costMs = durationMs;
        }
        return this;
    }

    public ChatToolTraceVO setCostMs(Integer costMs) {
        this.costMs = costMs;
        if (this.durationMs == null) {
            this.durationMs = costMs;
        }
        return this;
    }

    public Integer getDurationMs() {
        return durationMs != null ? durationMs : costMs;
    }

    public Integer getCostMs() {
        return costMs != null ? costMs : durationMs;
    }

    public ChatToolTraceVO setSummary(String summary) {
        this.summary = summary;
        if (this.outputSummary == null) {
            this.outputSummary = summary;
        }
        return this;
    }

    public ChatToolTraceVO setOutputSummary(String outputSummary) {
        this.outputSummary = outputSummary;
        if (this.summary == null) {
            this.summary = outputSummary;
        }
        return this;
    }

    public String getSummary() {
        return summary != null ? summary : outputSummary;
    }

    public String getOutputSummary() {
        return outputSummary != null ? outputSummary : summary;
    }

    public String getInput() {
        return input;
    }

    public ChatToolTraceVO setInput(String input) {
        this.input = input;
        return this;
    }

    /**
     * 将垂直分表实体转换为前端契约 VO
     */
    public static ChatToolTraceVO fromEntity(ChatMessageToolTrace entity) {
        if (entity == null) {
            return null;
        }
        ChatToolTraceVO vo = new ChatToolTraceVO();
        vo.setCallId("trace_" + entity.getId());
        vo.setToolName(entity.getToolName());
        vo.setName(entity.getToolName());
        vo.setDisplayName(entity.getDisplayName());
        vo.setStatus(entity.getToolStatus());
        vo.setInput(entity.getInputSummary());
        vo.setOutputSummary(entity.getOutputSummary());
        vo.setSummary(entity.getOutputSummary());
        vo.setDurationMs(entity.getCostMs());
        vo.setCostMs(entity.getCostMs());
        vo.setStep(entity.getStepOrder());
        vo.setToolType("BUILTIN");
        return vo;
    }
}
