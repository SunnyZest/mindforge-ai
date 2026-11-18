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
 * Agent 动态工具注册表（BUILTIN / HTTP_API / MCP_HTTP）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("sys_agent_tool")
@Schema(description = "Agent 动态工具注册表")
public class SysAgentTool implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @Schema(description = "工具唯一编码（Function Calling 函数名）")
    private String code;

    @Schema(description = "展示名称")
    private String name;

    @Schema(description = "给大模型看的功能描述")
    private String description;

    @Schema(description = "工具类型：BUILTIN / HTTP_API / MCP_HTTP")
    private String toolType;

    @Schema(description = "入参 JSON Schema")
    private String parametersSchema;

    @Schema(description = "HTTP_API 目标地址或 MCP_HTTP 服务地址")
    private String httpUrl;

    @Schema(description = "HTTP 请求方法：GET / POST / PUT")
    private String httpMethod;

    @Schema(description = "MCP_HTTP 远端原始工具名")
    private String mcpToolName;

    @Schema(description = "AES 加密后的敏感请求头 JSON")
    private String authHeadersCipher;

    @Schema(description = "敏感请求头脱敏提示")
    private String authHeadersHint;

    @Schema(description = "单次执行超时（秒）")
    private Integer timeoutSeconds;

    @Schema(description = "1 启用 / 0 禁用")
    private Integer status;

    @Schema(description = "排序，越小越靠前")
    private Integer sortOrder;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
