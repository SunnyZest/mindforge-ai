package com.zest.mindforgeai.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.SysAgentSkillMapper;
import com.zest.mindforgeai.mapper.SysAgentToolMapper;
import com.zest.mindforgeai.pojo.dto.AgentToolCreateDTO;
import com.zest.mindforgeai.pojo.dto.McpImportDTO;
import com.zest.mindforgeai.pojo.entity.SysAgentSkill;
import com.zest.mindforgeai.pojo.entity.SysAgentTool;
import com.zest.mindforgeai.pojo.vo.AgentToolVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.security.util.AesCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AdminAgentServiceImpl} 纯单元测试（不依赖数据库）。
 *
 * @author crx
 * @since 2026-11-18
 */
class AdminAgentServiceImplTest {

    private SysAgentToolMapper toolMapper;
    private SysAgentSkillMapper skillMapper;
    private AesCipher aesCipher;
    private AuditService auditService;
    private AiServiceClient aiServiceClient;
    private AdminAgentServiceImpl service;

    @BeforeEach
    void setUp() {
        toolMapper = mock(SysAgentToolMapper.class);
        skillMapper = mock(SysAgentSkillMapper.class);
        aesCipher = mock(AesCipher.class);
        auditService = mock(AuditService.class);
        aiServiceClient = mock(AiServiceClient.class);

        when(aesCipher.encrypt(anyString())).thenAnswer(inv -> "ENC:" + inv.getArgument(0));
        service = new AdminAgentServiceImpl(
                toolMapper, skillMapper, aesCipher, auditService, aiServiceClient, new ObjectMapper());
    }

    @Test
    @DisplayName("新建 HTTP_API 工具：校验 Schema、AES 加密密钥头并主动刷新 Python 缓存")
    void createHttpToolEncryptsHeadersAndRefreshes() {
        AgentToolCreateDTO dto = new AgentToolCreateDTO();
        dto.setCode("company_salary_lookup");
        dto.setName("薪资行情查询");
        dto.setDescription("查询目标城市与岗位的市场薪资中位数");
        dto.setToolType("HTTP_API");
        dto.setHttpUrl("https://api.example.com/salary");
        dto.setHttpMethod("POST");
        dto.setParametersSchema("{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}");
        dto.setAuthHeaders(Map.of("Authorization", "Bearer sk-secret-123"));

        when(toolMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            SysAgentTool t = inv.getArgument(0);
            t.setId(9001L);
            when(toolMapper.selectById(9001L)).thenReturn(t);
            return 1;
        }).when(toolMapper).insert(any(SysAgentTool.class));

        AgentToolVO vo = service.createTool(dto);

        assertThat(vo.getId()).isEqualTo("9001");
        assertThat(vo.getCode()).isEqualTo("company_salary_lookup");
        assertThat(vo.getHasAuthHeaders()).isTrue();
        assertThat(vo.getAuthHeadersHint()).contains("Authorization").doesNotContain("sk-secret-123");
        verify(aesCipher).encrypt(anyString());
        verify(aiServiceClient).refreshAgentConfigQuietly();
    }

    @Test
    @DisplayName("禁止手工创建 BUILTIN 工具与非合法 JSON Schema")
    void rejectBuiltinCreateAndBadSchema() {
        AgentToolCreateDTO builtinDto = new AgentToolCreateDTO();
        builtinDto.setCode("fake_builtin");
        builtinDto.setName("伪造内置");
        builtinDto.setDescription("desc");
        builtinDto.setToolType("BUILTIN");
        builtinDto.setHttpUrl("https://example.com");

        BizException ex1 = assertThrows(BizException.class, () -> service.createTool(builtinDto));
        assertThat(ex1.getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        AgentToolCreateDTO badSchema = new AgentToolCreateDTO();
        badSchema.setCode("bad_schema_tool");
        badSchema.setName("坏 Schema");
        badSchema.setDescription("desc");
        badSchema.setToolType("HTTP_API");
        badSchema.setHttpUrl("https://example.com");
        badSchema.setParametersSchema("{\"type\":\"array\"}");

        BizException ex2 = assertThrows(BizException.class, () -> service.createTool(badSchema));
        assertThat(ex2.getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("禁止删除 BUILTIN 工具与内置 Skill")
    void rejectDeleteBuiltinToolAndSkill() {
        when(toolMapper.selectById(1001L)).thenReturn(new SysAgentTool()
                .setId(1001L).setCode("query_user_jobs").setToolType("BUILTIN"));
        BizException exTool = assertThrows(BizException.class, () -> service.deleteTool(1001L));
        assertThat(exTool.getCode()).isEqualTo(ErrorCode.STATUS_CONFLICT.getCode());

        when(skillMapper.selectById(2001L)).thenReturn(new SysAgentSkill()
                .setId(2001L).setCode("targeted_interview_prep").setIsBuiltin(1));
        BizException exSkill = assertThrows(BizException.class, () -> service.deleteSkill(2001L));
        assertThat(exSkill.getCode()).isEqualTo(ErrorCode.STATUS_CONFLICT.getCode());
    }

    @Test
    @DisplayName("批量导入 MCP 工具自动规范化工具编码并保留远端原始名")
    void importMcpToolsSanitizesCode() {
        McpImportDTO dto = new McpImportDTO();
        dto.setServerUrl("https://mcp.example.com/rpc");
        dto.setCodePrefix("mcp_gh_");
        McpImportDTO.ToolItem item = new McpImportDTO.ToolItem();
        item.setRemoteName("search-repositories");
        item.setDisplayName("GitHub 仓库搜索");
        item.setDescription("搜索开源项目仓库");
        dto.setTools(List.of(item));

        when(toolMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            SysAgentTool t = inv.getArgument(0);
            t.setId(9002L);
            when(toolMapper.selectById(9002L)).thenReturn(t);
            return 1;
        }).when(toolMapper).insert(any(SysAgentTool.class));

        List<AgentToolVO> imported = service.importMcpTools(dto);

        assertThat(imported).hasSize(1);
        assertThat(imported.get(0).getCode()).isEqualTo("mcp_gh_search_repositories");
        assertThat(imported.get(0).getMcpToolName()).isEqualTo("search-repositories");
        assertThat(imported.get(0).getToolType()).isEqualTo("MCP_HTTP");
        verify(aiServiceClient).refreshAgentConfigQuietly();
    }
}
