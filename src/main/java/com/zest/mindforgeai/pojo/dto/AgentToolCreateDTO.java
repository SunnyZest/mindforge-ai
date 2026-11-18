package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理端新增 Agent 工具请求（支持 HTTP_API / MCP_HTTP）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "新增 Agent 工具")
@Data
public class AgentToolCreateDTO {

    @Schema(description = "工具唯一编码（OpenAI Function Calling 函数名，仅允许小写字母/数字/下划线）")
    @NotBlank(message = "工具编码不能为空")
    @Pattern(regexp = "^[a-z][a-z0-9_]{1,63}$", message = "工具编码须以小写字母开头，由 2~64 位小写字母、数字或下划线组成")
    private String code;

    @Schema(description = "展示名称")
    @NotBlank(message = "工具名称不能为空")
    @Size(max = 128, message = "工具名称最长 128 个字符")
    private String name;

    @Schema(description = "给大模型看的功能描述")
    @NotBlank(message = "工具描述不能为空")
    @Size(max = 1000, message = "工具描述最长 1000 个字符")
    private String description;

    @Schema(description = "工具类型：HTTP_API / MCP_HTTP")
    @NotBlank(message = "工具类型不能为空")
    private String toolType;

    @Schema(description = "JSON Schema 入参契约字符串，留空则默认空对象")
    private String parametersSchema;

    @Schema(description = "目标 HTTP URL 或 MCP Server URL")
    @NotBlank(message = "服务地址 httpUrl 不能为空")
    @Size(max = 1000, message = "服务地址最长 1000 个字符")
    private String httpUrl;

    @Schema(description = "HTTP 方法（仅 HTTP_API 生效）：GET / POST / PUT")
    private String httpMethod = "POST";

    @Schema(description = "远端 MCP 工具名（仅 MCP_HTTP 生效，留空默认与 code 一致）")
    @Size(max = 128, message = "MCP 工具名最长 128 个字符")
    private String mcpToolName;

    @Schema(description = "可选的鉴权请求头（入库时 AES 加密保存）")
    private Map<String, String> authHeaders;

    @Schema(description = "单次超时（秒），1~60，默认 15")
    @Min(value = 1, message = "超时至少 1 秒")
    @Max(value = 60, message = "超时最多 60 秒")
    private Integer timeoutSeconds = 15;

    @Schema(description = "1 启用 / 0 禁用，默认 1")
    private Integer status = 1;

    @Schema(description = "排序（越小越靠前），默认 100")
    private Integer sortOrder = 100;
}
