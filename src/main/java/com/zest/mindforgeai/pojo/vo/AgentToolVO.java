package com.zest.mindforgeai.pojo.vo;

import com.zest.mindforgeai.pojo.entity.SysAgentTool;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理端展示用 Agent 工具 VO（绝不包含解密后的密钥头明文）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "Agent 工具信息")
@Data
public class AgentToolVO {

    private String id;
    private String code;
    private String name;
    private String description;
    private String toolType;
    private String parametersSchema;
    private String httpUrl;
    private String httpMethod;
    private String mcpToolName;
    private Boolean hasAuthHeaders;
    private String authHeadersHint;
    private Integer timeoutSeconds;
    private Integer status;
    private Integer sortOrder;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static AgentToolVO of(SysAgentTool entity) {
        AgentToolVO vo = new AgentToolVO();
        vo.setId(String.valueOf(entity.getId()));
        vo.setCode(entity.getCode());
        vo.setName(entity.getName());
        vo.setDescription(entity.getDescription());
        vo.setToolType(entity.getToolType());
        vo.setParametersSchema(entity.getParametersSchema());
        vo.setHttpUrl(entity.getHttpUrl());
        vo.setHttpMethod(entity.getHttpMethod());
        vo.setMcpToolName(entity.getMcpToolName());
        vo.setHasAuthHeaders(entity.getAuthHeadersCipher() != null && !entity.getAuthHeadersCipher().isBlank());
        vo.setAuthHeadersHint(entity.getAuthHeadersHint());
        vo.setTimeoutSeconds(entity.getTimeoutSeconds());
        vo.setStatus(entity.getStatus());
        vo.setSortOrder(entity.getSortOrder());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setUpdatedAt(entity.getUpdatedAt());
        return vo;
    }
}
