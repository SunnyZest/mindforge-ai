package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 内部接口专用：汇总下发给 Python AI 服务的全部启用工具与技能。
 *
 * @author crx
 * @since 2026-11-18
 */
@Schema(description = "Agent 运行时配置快照")
@Data
public class AgentRuntimeConfigVO {

    private List<AgentToolRuntimeVO> tools;
    private List<AgentSkillRuntimeVO> skills;
}
