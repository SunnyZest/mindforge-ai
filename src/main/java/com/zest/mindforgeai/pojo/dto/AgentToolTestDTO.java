package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Map;

/**
 * 管理端在线试运行单个 Agent 工具请求。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "试运行 Agent 工具")
@Data
public class AgentToolTestDTO {

    @Schema(description = "调用入参（JSON 对象）")
    private Map<String, Object> arguments;

    @Schema(description = "测试 BUILTIN 知识库检索时的可选知识库 ID")
    private String knowledgeBaseId;
}
