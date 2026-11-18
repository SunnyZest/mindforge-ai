package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理端修改 Agent 工具请求。
 * <p>
 * BUILTIN 工具允许修改名称、描述、超时、状态与排序，但不允许修改 code/toolType/httpUrl。
 * authHeaders 传 null 表示保持原加密头不变；传空 Map 表示清空。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "修改 Agent 工具")
@Data
public class AgentToolUpdateDTO {

    @Size(max = 128, message = "工具名称最长 128 个字符")
    private String name;

    @Size(max = 1000, message = "工具描述最长 1000 个字符")
    private String description;

    private String parametersSchema;

    @Size(max = 1000, message = "服务地址最长 1000 个字符")
    private String httpUrl;

    private String httpMethod;

    @Size(max = 128, message = "MCP 工具名最长 128 个字符")
    private String mcpToolName;

    @Schema(description = "鉴权请求头：null 保持不变，空 Map 清空，非空则重新加密覆盖")
    private Map<String, String> authHeaders;

    @Min(value = 1, message = "超时至少 1 秒")
    @Max(value = 60, message = "超时最多 60 秒")
    private Integer timeoutSeconds;

    private Integer status;

    private Integer sortOrder;
}
