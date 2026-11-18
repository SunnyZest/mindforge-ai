package com.zest.mindforgeai.pojo.vo;

import com.zest.mindforgeai.pojo.entity.SysAgentSkill;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理端展示用 Agent 领域技能 VO。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "Agent 领域技能信息")
@Data
public class AgentSkillVO {

    private String id;
    private String code;
    private String name;
    private String description;
    private String instructionMarkdown;
    private String recommendedTools;
    private Boolean isBuiltin;
    private Integer status;
    private Integer sortOrder;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static AgentSkillVO of(SysAgentSkill entity) {
        AgentSkillVO vo = new AgentSkillVO();
        vo.setId(String.valueOf(entity.getId()));
        vo.setCode(entity.getCode());
        vo.setName(entity.getName());
        vo.setDescription(entity.getDescription());
        vo.setInstructionMarkdown(entity.getInstructionMarkdown());
        vo.setRecommendedTools(entity.getRecommendedTools());
        vo.setIsBuiltin(entity.getIsBuiltin() != null && entity.getIsBuiltin() == 1);
        vo.setStatus(entity.getStatus());
        vo.setSortOrder(entity.getSortOrder());
        vo.setCreatedAt(entity.getCreatedAt());
        vo.setUpdatedAt(entity.getUpdatedAt());
        return vo;
    }
}
