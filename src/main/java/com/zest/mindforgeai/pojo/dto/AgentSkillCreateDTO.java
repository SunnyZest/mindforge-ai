package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理端新增 Agent 领域技能（Skill）请求。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "新增 Agent 技能")
@Data
public class AgentSkillCreateDTO {

    @NotBlank(message = "技能编码不能为空")
    @Pattern(regexp = "^[a-z][a-z0-9_]{1,63}$", message = "技能编码须以小写字母开头，由 2~64 位小写字母、数字或下划线组成")
    private String code;

    @NotBlank(message = "技能名称不能为空")
    @Size(max = 128)
    private String name;

    @NotBlank(message = "触发场景摘要不能为空")
    @Size(max = 512)
    private String description;

    @NotBlank(message = "完整 SOP 手册内容不能为空")
    @Size(max = 20000)
    private String instructionMarkdown;

    @Size(max = 512)
    private String recommendedTools;

    private Integer status = 1;

    private Integer sortOrder = 100;
}
