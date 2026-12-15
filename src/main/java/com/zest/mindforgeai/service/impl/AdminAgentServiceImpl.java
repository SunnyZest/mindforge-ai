package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.client.ai.agent.dto.AgentRuntimeStatusResponse;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestRequest;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestResponse;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverRequest;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverResponse;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.SysAgentSkillMapper;
import com.zest.mindforgeai.mapper.SysAgentToolMapper;
import com.zest.mindforgeai.pojo.dto.AgentSkillCreateDTO;
import com.zest.mindforgeai.pojo.dto.AgentSkillUpdateDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolCreateDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolTestDTO;
import com.zest.mindforgeai.pojo.dto.AgentToolUpdateDTO;
import com.zest.mindforgeai.pojo.dto.McpDiscoverDTO;
import com.zest.mindforgeai.pojo.dto.McpImportDTO;
import com.zest.mindforgeai.pojo.entity.SysAgentSkill;
import com.zest.mindforgeai.pojo.entity.SysAgentTool;
import com.zest.mindforgeai.pojo.vo.AgentSkillVO;
import com.zest.mindforgeai.pojo.vo.AgentToolVO;
import com.zest.mindforgeai.service.AdminAgentService;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.security.util.AesCipher;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 管理端 Agent 动态工具箱与技能库实现。
 *
 * @author crx
 * @since 2026-11-18
 */
@Slf4j
@Service
public class AdminAgentServiceImpl implements AdminAgentService {

    private static final String TYPE_BUILTIN = "BUILTIN";
    private static final String TYPE_HTTP_API = "HTTP_API";
    private static final String TYPE_MCP_HTTP = "MCP_HTTP";
    private static final Set<String> CREATABLE_TYPES = Set.of(TYPE_HTTP_API, TYPE_MCP_HTTP);
    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT");
    private static final String DEFAULT_EMPTY_SCHEMA = "{\"type\":\"object\",\"properties\":{}}";
    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{1,63}$");

    private final SysAgentToolMapper toolMapper;
    private final SysAgentSkillMapper skillMapper;
    private final AesCipher aesCipher;
    private final AuditService auditService;
    private final AiServiceClient aiServiceClient;
    private final ObjectMapper objectMapper;

    public AdminAgentServiceImpl(SysAgentToolMapper toolMapper,
                                 SysAgentSkillMapper skillMapper,
                                 AesCipher aesCipher,
                                 AuditService auditService,
                                 AiServiceClient aiServiceClient,
                                 ObjectMapper objectMapper) {
        this.toolMapper = toolMapper;
        this.skillMapper = skillMapper;
        this.aesCipher = aesCipher;
        this.auditService = auditService;
        this.aiServiceClient = aiServiceClient;
        this.objectMapper = objectMapper;
    }

    // ==================== 工具管理 ====================

    @Override
    public List<AgentToolVO> listTools(String toolType, Integer status) {
        List<SysAgentTool> list = toolMapper.selectList(
                new LambdaQueryWrapper<SysAgentTool>()
                        .eq(StringUtils.hasText(toolType), SysAgentTool::getToolType,
                                toolType != null ? toolType.trim().toUpperCase(Locale.ROOT) : null)
                        .eq(status != null, SysAgentTool::getStatus, status)
                        .orderByAsc(SysAgentTool::getSortOrder)
                        .orderByAsc(SysAgentTool::getId));
        return list.stream().map(AgentToolVO::of).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentToolVO createTool(AgentToolCreateDTO dto) {
        String code = dto.getCode().trim();
        String toolType = dto.getToolType().trim().toUpperCase(Locale.ROOT);
        if (!CREATABLE_TYPES.contains(toolType)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "仅允许新建 HTTP_API 或 MCP_HTTP 类型工具");
        }
        String httpMethod = normalizeHttpMethod(dto.getHttpMethod());
        String schema = validateAndNormalizeSchema(dto.getParametersSchema());

        ensureToolCodeUnique(code, null);

        SysAgentTool entity = new SysAgentTool()
                .setCode(code)
                .setName(dto.getName().trim())
                .setDescription(dto.getDescription().trim())
                .setToolType(toolType)
                .setParametersSchema(schema)
                .setHttpUrl(dto.getHttpUrl().trim())
                .setHttpMethod(httpMethod)
                .setMcpToolName(TYPE_MCP_HTTP.equals(toolType)
                        ? (StringUtils.hasText(dto.getMcpToolName()) ? dto.getMcpToolName().trim() : code)
                        : null)
                .setTimeoutSeconds(Objects.requireNonNullElse(dto.getTimeoutSeconds(), 15))
                .setStatus(normalizeStatus(dto.getStatus(), 1))
                .setSortOrder(Objects.requireNonNullElse(dto.getSortOrder(), 100));

        applyAuthHeaders(entity, dto.getAuthHeaders());
        toolMapper.insert(entity);

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_TOOL_CREATE,
                AuditConstants.RESOURCE_AGENT_TOOL,
                String.valueOf(entity.getId()),
                Map.of("code", code, "toolType", toolType, "name", entity.getName()));

        refreshAgentConfigAfterCommit();
        return AgentToolVO.of(toolMapper.selectById(entity.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentToolVO updateTool(Long id, AgentToolUpdateDTO dto) {
        SysAgentTool existing = toolMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.AGENT_TOOL_NOT_FOUND);
        }

        applyCommonToolUpdates(existing, dto);
        if (!TYPE_BUILTIN.equals(existing.getToolType())) {
            applyCustomToolUpdates(existing, dto);
        }

        toolMapper.updateById(existing);

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_TOOL_UPDATE,
                AuditConstants.RESOURCE_AGENT_TOOL,
                String.valueOf(existing.getId()),
                Map.of("code", existing.getCode(), "status", existing.getStatus()));

        refreshAgentConfigAfterCommit();
        return AgentToolVO.of(toolMapper.selectById(existing.getId()));
    }

    private void applyCommonToolUpdates(SysAgentTool existing, AgentToolUpdateDTO dto) {
        if (StringUtils.hasText(dto.getName())) {
            existing.setName(dto.getName().trim());
        }
        if (StringUtils.hasText(dto.getDescription())) {
            existing.setDescription(dto.getDescription().trim());
        }
        if (dto.getTimeoutSeconds() != null) {
            existing.setTimeoutSeconds(dto.getTimeoutSeconds());
        }
        if (dto.getStatus() != null) {
            existing.setStatus(normalizeStatus(dto.getStatus(), 1));
        }
        if (dto.getSortOrder() != null) {
            existing.setSortOrder(dto.getSortOrder());
        }
    }

    private void applyCustomToolUpdates(SysAgentTool existing, AgentToolUpdateDTO dto) {
        if (dto.getParametersSchema() != null) {
            existing.setParametersSchema(validateAndNormalizeSchema(dto.getParametersSchema()));
        }
        if (StringUtils.hasText(dto.getHttpUrl())) {
            existing.setHttpUrl(dto.getHttpUrl().trim());
        }
        if (StringUtils.hasText(dto.getHttpMethod())) {
            existing.setHttpMethod(normalizeHttpMethod(dto.getHttpMethod()));
        }
        if (TYPE_MCP_HTTP.equals(existing.getToolType()) && StringUtils.hasText(dto.getMcpToolName())) {
            existing.setMcpToolName(dto.getMcpToolName().trim());
        }
        if (dto.getAuthHeaders() != null) {
            applyAuthHeaders(existing, dto.getAuthHeaders());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTool(Long id) {
        SysAgentTool existing = toolMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.AGENT_TOOL_NOT_FOUND);
        }
        if (TYPE_BUILTIN.equals(existing.getToolType())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "系统内置工具不可删除，如需停用请将状态设为禁用");
        }

        toolMapper.deleteById(id);

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_TOOL_DELETE,
                AuditConstants.RESOURCE_AGENT_TOOL,
                String.valueOf(id),
                Map.of("code", existing.getCode(), "toolType", existing.getToolType()));

        refreshAgentConfigAfterCommit();
    }

    @Override
    public AgentToolTestResponse testTool(Long id, AgentToolTestDTO dto) {
        SysAgentTool tool = toolMapper.selectById(id);
        if (tool == null) {
            throw new BizException(ErrorCode.AGENT_TOOL_NOT_FOUND);
        }

        JsonNode schemaNode;
        try {
            schemaNode = objectMapper.readTree(
                    StringUtils.hasText(tool.getParametersSchema()) ? tool.getParametersSchema() : DEFAULT_EMPTY_SCHEMA);
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "工具 JSON Schema 格式异常");
        }

        Map<String, String> decryptedHeaders = decryptHeaders(tool);
        Long currentUserId = SecurityUtils.getUserId();

        return aiServiceClient.testAgentTool(new AgentToolTestRequest(
                tool.getCode(),
                tool.getName(),
                tool.getDescription(),
                tool.getToolType(),
                schemaNode,
                tool.getHttpUrl(),
                tool.getHttpMethod(),
                tool.getMcpToolName(),
                decryptedHeaders,
                tool.getTimeoutSeconds(),
                dto == null || dto.getArguments() == null ? Map.of() : dto.getArguments(),
                currentUserId != null ? String.valueOf(currentUserId) : null,
                dto != null ? dto.getKnowledgeBaseId() : null));
    }

    // ==================== MCP 发现与导入 ====================

    @Override
    public McpDiscoverResponse discoverMcpTools(McpDiscoverDTO dto) {
        return aiServiceClient.discoverMcpTools(new McpDiscoverRequest(
                dto.getServerUrl().trim(),
                dto.getAuthHeaders() == null ? Map.of() : dto.getAuthHeaders(),
                Objects.requireNonNullElse(dto.getTimeoutSeconds(), 15)));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<AgentToolVO> importMcpTools(McpImportDTO dto) {
        String prefix = dto.getCodePrefix() == null ? "" : dto.getCodePrefix().trim().toLowerCase(Locale.ROOT);
        List<AgentToolVO> imported = new ArrayList<>();

        for (McpImportDTO.ToolItem item : dto.getTools()) {
            String remoteName = item.getRemoteName().trim();
            String localCode = sanitizeToolCode(prefix + remoteName);
            ensureToolCodeUnique(localCode, null);

            SysAgentTool entity = new SysAgentTool()
                    .setCode(localCode)
                    .setName(StringUtils.hasText(item.getDisplayName()) ? item.getDisplayName().trim() : remoteName)
                    .setDescription(item.getDescription().trim())
                    .setToolType(TYPE_MCP_HTTP)
                    .setParametersSchema(validateAndNormalizeSchema(item.getParametersSchema()))
                    .setHttpUrl(dto.getServerUrl().trim())
                    .setHttpMethod("POST")
                    .setMcpToolName(remoteName)
                    .setTimeoutSeconds(Objects.requireNonNullElse(dto.getTimeoutSeconds(), 15))
                    .setStatus(1)
                    .setSortOrder(200);

            applyAuthHeaders(entity, dto.getAuthHeaders());
            toolMapper.insert(entity);
            imported.add(AgentToolVO.of(toolMapper.selectById(entity.getId())));
        }

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_MCP_IMPORT,
                AuditConstants.RESOURCE_AGENT_TOOL,
                dto.getServerUrl().trim(),
                Map.of("count", imported.size(), "codes", imported.stream().map(AgentToolVO::getCode).toList()));

        refreshAgentConfigAfterCommit();
        return imported;
    }

    // ==================== Skills 管理 ====================

    @Override
    public List<AgentSkillVO> listSkills(Integer status) {
        List<SysAgentSkill> list = skillMapper.selectList(
                new LambdaQueryWrapper<SysAgentSkill>()
                        .eq(status != null, SysAgentSkill::getStatus, status)
                        .orderByAsc(SysAgentSkill::getSortOrder)
                        .orderByAsc(SysAgentSkill::getId));
        return list.stream().map(AgentSkillVO::of).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentSkillVO createSkill(AgentSkillCreateDTO dto) {
        String code = dto.getCode().trim();
        Long dup = skillMapper.selectCount(new LambdaQueryWrapper<SysAgentSkill>().eq(SysAgentSkill::getCode, code));
        if (dup != null && dup > 0) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "技能编码已存在：" + code);
        }

        SysAgentSkill entity = new SysAgentSkill()
                .setCode(code)
                .setName(dto.getName().trim())
                .setDescription(dto.getDescription().trim())
                .setInstructionMarkdown(dto.getInstructionMarkdown().trim())
                .setRecommendedTools(dto.getRecommendedTools() != null ? dto.getRecommendedTools().trim() : null)
                .setIsBuiltin(0)
                .setStatus(normalizeStatus(dto.getStatus(), 1))
                .setSortOrder(Objects.requireNonNullElse(dto.getSortOrder(), 100));

        skillMapper.insert(entity);

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_SKILL_CREATE,
                AuditConstants.RESOURCE_AGENT_SKILL,
                String.valueOf(entity.getId()),
                Map.of("code", code, "name", entity.getName()));

        refreshAgentConfigAfterCommit();
        return AgentSkillVO.of(skillMapper.selectById(entity.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentSkillVO updateSkill(Long id, AgentSkillUpdateDTO dto) {
        SysAgentSkill existing = skillMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.AGENT_SKILL_NOT_FOUND);
        }

        if (StringUtils.hasText(dto.getName())) {
            existing.setName(dto.getName().trim());
        }
        if (StringUtils.hasText(dto.getDescription())) {
            existing.setDescription(dto.getDescription().trim());
        }
        if (StringUtils.hasText(dto.getInstructionMarkdown())) {
            existing.setInstructionMarkdown(dto.getInstructionMarkdown().trim());
        }
        if (dto.getRecommendedTools() != null) {
            existing.setRecommendedTools(dto.getRecommendedTools().trim());
        }
        if (dto.getStatus() != null) {
            existing.setStatus(normalizeStatus(dto.getStatus(), 1));
        }
        if (dto.getSortOrder() != null) {
            existing.setSortOrder(dto.getSortOrder());
        }

        skillMapper.updateById(existing);

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_SKILL_UPDATE,
                AuditConstants.RESOURCE_AGENT_SKILL,
                String.valueOf(existing.getId()),
                Map.of("code", existing.getCode(), "status", existing.getStatus()));

        refreshAgentConfigAfterCommit();
        return AgentSkillVO.of(skillMapper.selectById(existing.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSkill(Long id) {
        SysAgentSkill existing = skillMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ErrorCode.AGENT_SKILL_NOT_FOUND);
        }
        if (existing.getIsBuiltin() != null && existing.getIsBuiltin() == 1) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "系统内置技能不可删除，如需停用请将状态设为禁用");
        }

        skillMapper.deleteById(id);

        auditService.recordSuccess(
                AuditConstants.ACTION_AGENT_SKILL_DELETE,
                AuditConstants.RESOURCE_AGENT_SKILL,
                String.valueOf(id),
                Map.of("code", existing.getCode()));

        refreshAgentConfigAfterCommit();
    }

    @Override
    public AgentRuntimeStatusResponse getRuntimeStatus() {
        return aiServiceClient.getAgentRuntimeStatus();
    }

    @Override
    public AgentRuntimeStatusResponse refreshRuntimeConfig() {
        return aiServiceClient.refreshAgentConfig();
    }

    // ==================== 内部校验与加解密助手 ====================

    /**
     * 在当前数据库事务提交后再通知 Python 拉取最新配置。
     * 若在 @Transactional 内部直接发 HTTP，Python 回调 Java 查询时在 MySQL REPEATABLE READ 下会读到未提交的旧数据。
     */
    private void refreshAgentConfigAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    aiServiceClient.refreshAgentConfigQuietly();
                }
            });
        } else {
            aiServiceClient.refreshAgentConfigQuietly();
        }
    }

    private static Integer normalizeStatus(Integer status, int defaultVal) {
        if (status == null) {
            return defaultVal;
        }
        return status == 0 ? 0 : 1;
    }

    private void ensureToolCodeUnique(String code, Long excludeId) {
        Long count = toolMapper.selectCount(new LambdaQueryWrapper<SysAgentTool>()
                .eq(SysAgentTool::getCode, code)
                .ne(excludeId != null, SysAgentTool::getId, excludeId));
        if (count != null && count > 0) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "工具编码已存在：" + code);
        }
    }

    private String normalizeHttpMethod(String method) {
        String m = StringUtils.hasText(method) ? method.trim().toUpperCase(Locale.ROOT) : "POST";
        if (!ALLOWED_METHODS.contains(m)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "HTTP 方法仅支持 GET / POST / PUT");
        }
        return m;
    }

    private String validateAndNormalizeSchema(String raw) {
        if (!StringUtils.hasText(raw)) {
            return DEFAULT_EMPTY_SCHEMA;
        }
        try {
            JsonNode node = objectMapper.readTree(raw.trim());
            if (!node.isObject()) {
                throw new BizException(ErrorCode.PARAM_INVALID, "parametersSchema 必须是合法的 JSON Object");
            }
            if (!"object".equals(node.path("type").asText(""))) {
                throw new BizException(ErrorCode.PARAM_INVALID, "parametersSchema 顶层必须包含 \"type\": \"object\"");
            }
            return objectMapper.writeValueAsString(node);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "parametersSchema 不是合法 JSON：" + e.getMessage());
        }
    }

    private void applyAuthHeaders(SysAgentTool entity, Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            entity.setAuthHeadersCipher(null);
            entity.setAuthHeadersHint(null);
            return;
        }
        Map<String, String> clean = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (StringUtils.hasText(e.getKey()) && e.getValue() != null) {
                clean.put(e.getKey().trim(), e.getValue().trim());
            }
        }
        if (clean.isEmpty()) {
            entity.setAuthHeadersCipher(null);
            entity.setAuthHeadersHint(null);
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(clean);
            entity.setAuthHeadersCipher(aesCipher.encrypt(json));
            String keysPreview = String.join(", ", clean.keySet());
            String hint = "已配置 " + clean.size() + " 项请求头 (" + keysPreview + ")";
            entity.setAuthHeadersHint(hint.length() > 120 ? hint.substring(0, 120) + "..." : hint);
        } catch (Exception e) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "加密鉴权请求头失败");
        }
    }

    private Map<String, String> decryptHeaders(SysAgentTool tool) {
        if (!StringUtils.hasText(tool.getAuthHeadersCipher())) {
            return Map.of();
        }
        try {
            String plain = aesCipher.decrypt(tool.getAuthHeadersCipher());
            return objectMapper.readValue(plain, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("解密工具 {} 的请求头失败：{}", tool.getCode(), e.getMessage());
            return Map.of();
        }
    }

    private static String sanitizeToolCode(String raw) {
        String cleaned = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (cleaned.isEmpty() || !Character.isLetter(cleaned.charAt(0))) {
            cleaned = "mcp_" + cleaned;
        }
        if (cleaned.length() > 64) {
            cleaned = cleaned.substring(0, 64);
        }
        if (!CODE_PATTERN.matcher(cleaned).matches()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "无法将远端工具名规范化为合法工具编码：" + raw);
        }
        return cleaned;
    }
}
