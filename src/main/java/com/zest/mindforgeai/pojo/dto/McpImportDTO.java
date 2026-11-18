package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 管理端批量导入已探测到的 MCP 工具请求。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "批量导入 MCP 工具")
@Data
public class McpImportDTO {

    @Schema(description = "MCP Server 地址")
    @NotBlank(message = "MCP Server 地址不能为空")
    @Size(max = 1000)
    private String serverUrl;

    @Schema(description = "可选的鉴权请求头（AES 加密存储）")
    private Map<String, String> authHeaders;

    @Schema(description = "可选的本地工具编码前缀，例如 mcp_github_，避免与已有工具重名")
    @Size(max = 24)
    private String codePrefix;

    @Min(1)
    @Max(60)
    private Integer timeoutSeconds = 15;

    @NotEmpty(message = "请至少选择一个要导入的工具")
    @Valid
    private List<ToolItem> tools;

    @Data
    public static class ToolItem {

        @NotBlank(message = "远端工具名不能为空")
        private String remoteName;

        @Schema(description = "展示名称，留空默认使用远端工具名")
        private String displayName;

        @NotBlank(message = "工具描述不能为空")
        private String description;

        @Schema(description = "JSON Schema 字符串")
        private String parametersSchema;
    }
}
