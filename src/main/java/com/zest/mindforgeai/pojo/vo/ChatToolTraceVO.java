package com.zest.mindforgeai.pojo.vo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.util.Map;

/**
 * Agent 单次工具调度轨迹（持久化在 chat_message.tool_trace_json，供历史消息回放）。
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

    @Schema(description = "展示名称")
    private String displayName;

    @Schema(description = "工具类型：BUILTIN / HTTP_API / MCP_HTTP / SKILL")
    private String toolType;

    @Schema(description = "调用入参")
    private Map<String, Object> arguments;

    @Schema(description = "所属轮次（从 1 开始）")
    private Integer step;

    @Schema(description = "执行状态：running / success / error")
    private String status;

    @Schema(description = "执行耗时（毫秒）")
    private Integer durationMs;

    @Schema(description = "执行结果摘要")
    private String summary;
}
