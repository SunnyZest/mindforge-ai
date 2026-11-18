package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理端探测外部 MCP Server 工具列表请求。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "探测 MCP Server 工具")
@Data
public class McpDiscoverDTO {

    @Schema(description = "MCP Server Streamable HTTP 地址")
    @NotBlank(message = "MCP Server 地址不能为空")
    @Size(max = 1000, message = "服务地址最长 1000 个字符")
    private String serverUrl;

    @Schema(description = "可选的鉴权请求头")
    private Map<String, String> authHeaders;

    @Schema(description = "探测超时秒数，默认 15")
    @Min(1)
    @Max(60)
    private Integer timeoutSeconds = 15;
}
