package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 内部接口专用：下发给 Python AI 服务的运行态 Skill 定义。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "Python 运行态 Agent 技能配置")
@Data
public class AgentSkillRuntimeVO {

    private String id;
    private String code;
    private String name;
    private String description;
    private String instructionMarkdown;
    private String recommendedTools;
}
