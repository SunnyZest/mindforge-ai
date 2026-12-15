package com.zest.mindforgeai.service;

import com.zest.mindforgeai.client.ai.agent.dto.AgentRuntimeStatusResponse;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestRequest;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestResponse;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverRequest;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverResponse;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.pojo.dto.AgentSkillCreateDTO;
import com.zest.mindforgeai.pojo.dto.AgentSkillUpdateDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolCreateDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolTestDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolUpdateDTO;
import com.zest.mindforgeai.pojo.dto.McpDiscoverDTO;
import com.zest.mindforgeai.pojo.dto.McpImportDTO;
import com.zest.mindforgeai.pojo.vo.AgentSkillVO;
import com.zest.mindforgeai.pojo.vo.AgentToolVO;

import java.util.List;

/**
 * 管理端：Agent 动态工具（内置 / HTTP / MCP）与领域技能（Skills）管理服务。
 *
 * @author crx
 * @since 2026-11-18
 */
public interface AdminAgentService {

    List<AgentToolVO> listTools(String toolType, Integer status);

    AgentToolVO createTool(AgentToolCreateDTO dto);

    AgentToolVO updateTool(Long id, AgentToolUpdateDTO dto);

    void deleteTool(Long id);

    AgentToolTestResponse testTool(Long id, AgentToolTestDTO dto);

    McpDiscoverResponse discoverMcpTools(McpDiscoverDTO dto);

    List<AgentToolVO> importMcpTools(McpImportDTO dto);

    List<AgentSkillVO> listSkills(Integer status);

    AgentSkillVO createSkill(AgentSkillCreateDTO dto);

    AgentSkillVO updateSkill(Long id, AgentSkillUpdateDTO dto);

    void deleteSkill(Long id);

    AgentRuntimeStatusResponse getRuntimeStatus();

    AgentRuntimeStatusResponse refreshRuntimeConfig();
}
