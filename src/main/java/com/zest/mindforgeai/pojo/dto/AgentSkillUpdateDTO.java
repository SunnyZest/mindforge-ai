package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理端修改 Agent 领域技能请求。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "修改 Agent 技能")
@Data
public class AgentSkillUpdateDTO {

    @Size(max = 128)
    private String name;

    @Size(max = 512)
    private String description;

    @Size(max = 20000)
    private String instructionMarkdown;

    @Size(max = 512)
    private String recommendedTools;

    private Integer status;

    private Integer sortOrder;
}
