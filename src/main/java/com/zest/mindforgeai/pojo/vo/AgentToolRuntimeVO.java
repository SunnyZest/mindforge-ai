package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Map;

/**
 * 内部接口专用：下发给 Python AI 服务的运行态工具配置（含解密后的鉴权请求头）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "Python 运行态 Agent 工具配置")
@Data
public class AgentToolRuntimeVO {

    private String id;
    private String code;
    private String name;
    private String description;
    private String toolType;
    private String parametersSchema;
    private String httpUrl;
    private String httpMethod;
    private String mcpToolName;
    private Map<String, String> authHeaders;
    private Integer timeoutSeconds;
}
