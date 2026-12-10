package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.InterviewQuestionMapper;
import com.zest.mindforgeai.mapper.JobMapper;
import com.zest.mindforgeai.mapper.ResumeMapper;
import com.zest.mindforgeai.mapper.SysAgentSkillMapper;
import com.zest.mindforgeai.mapper.SysAgentToolMapper;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import com.zest.mindforgeai.pojo.entity.Job;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.entity.SysAgentSkill;
import com.zest.mindforgeai.pojo.entity.SysAgentTool;
import com.zest.mindforgeai.pojo.vo.AgentRuntimeConfigVO;
import com.zest.mindforgeai.pojo.vo.AgentSkillRuntimeVO;
import com.zest.mindforgeai.pojo.vo.AgentToolRuntimeVO;
import com.zest.mindforgeai.service.InternalAgentService;
import com.zest.mindforgeai.security.util.AesCipher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 内部接口服务实现（Python Agent 配置下发 + 严格用户隔离的业务数据回调）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Slf4j
@Service
public class InternalAgentServiceImpl implements InternalAgentService {

    private static final int ENABLED = 1;
    private static final BigDecimal MASTERY_THRESHOLD = BigDecimal.valueOf(75.0);

    private final SysAgentToolMapper toolMapper;
    private final SysAgentSkillMapper skillMapper;
    private final JobMapper jobMapper;
    private final ResumeMapper resumeMapper;
    private final InterviewMapper interviewMapper;
    private final InterviewQuestionMapper questionMapper;
    private final AesCipher aesCipher;
    private final ObjectMapper objectMapper;

    public InternalAgentServiceImpl(SysAgentToolMapper toolMapper,
                                    SysAgentSkillMapper skillMapper,
                                    JobMapper jobMapper,
                                    ResumeMapper resumeMapper,
                                    InterviewMapper interviewMapper,
                                    InterviewQuestionMapper questionMapper,
                                    AesCipher aesCipher,
                                    ObjectMapper objectMapper) {
        this.toolMapper = toolMapper;
        this.skillMapper = skillMapper;
        this.jobMapper = jobMapper;
        this.resumeMapper = resumeMapper;
        this.interviewMapper = interviewMapper;
        this.questionMapper = questionMapper;
        this.aesCipher = aesCipher;
        this.objectMapper = objectMapper;
    }

    @Override
    public AgentRuntimeConfigVO getRuntimeConfig() {
        List<SysAgentTool> tools = toolMapper.selectList(
                new LambdaQueryWrapper<SysAgentTool>()
                        .eq(SysAgentTool::getStatus, ENABLED)
                        .orderByAsc(SysAgentTool::getSortOrder)
                        .orderByAsc(SysAgentTool::getId));

        List<AgentToolRuntimeVO> toolVOs = new ArrayList<>(tools.size());
        for (SysAgentTool t : tools) {
            AgentToolRuntimeVO vo = new AgentToolRuntimeVO();
            vo.setId(String.valueOf(t.getId()));
            vo.setCode(t.getCode());
            vo.setName(t.getName());
            vo.setDescription(t.getDescription());
            vo.setToolType(t.getToolType());
            vo.setParametersSchema(t.getParametersSchema());
            vo.setHttpUrl(t.getHttpUrl());
            vo.setHttpMethod(t.getHttpMethod());
            vo.setMcpToolName(t.getMcpToolName());
            vo.setTimeoutSeconds(t.getTimeoutSeconds());
            vo.setAuthHeaders(decryptHeadersQuietly(t));
            toolVOs.add(vo);
        }

        List<SysAgentSkill> skills = skillMapper.selectList(
                new LambdaQueryWrapper<SysAgentSkill>()
                        .eq(SysAgentSkill::getStatus, ENABLED)
                        .orderByAsc(SysAgentSkill::getSortOrder)
                        .orderByAsc(SysAgentSkill::getId));

        List<AgentSkillRuntimeVO> skillVOs = skills.stream().map(s -> {
            AgentSkillRuntimeVO vo = new AgentSkillRuntimeVO();
            vo.setId(String.valueOf(s.getId()));
            vo.setCode(s.getCode());
            vo.setName(s.getName());
            vo.setDescription(s.getDescription());
            vo.setInstructionMarkdown(s.getInstructionMarkdown());
            vo.setRecommendedTools(s.getRecommendedTools());
            return vo;
        }).toList();

        AgentRuntimeConfigVO config = new AgentRuntimeConfigVO();
        config.setTools(toolVOs);
        config.setSkills(skillVOs);
        return config;
    }

    @Override
    public List<Map<String, Object>> queryUserJobs(Long userId, String keyword, String stage,
                                                   Integer daysAgo, Integer limit) {
        int safeLimit = clamp(limit, 10, 1, 20);
        LambdaQueryWrapper<Job> wrapper = new LambdaQueryWrapper<Job>()
                .eq(Job::getUserId, userId)
                .eq(StringUtils.hasText(stage), Job::getApplicationStage,
                        stage != null ? stage.trim().toUpperCase(Locale.ROOT) : null)
                .orderByDesc(Job::getUpdatedAt)
                .last("LIMIT " + safeLimit);

        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(Job::getTitle, kw).or().like(Job::getCompanyName, kw));
        }
        if (daysAgo != null && daysAgo > 0) {
            LocalDateTime since = LocalDateTime.now().minusDays(Math.min(daysAgo, 365));
            wrapper.and(w -> w.ge(Job::getCreatedAt, since).or().ge(Job::getUpdatedAt, since));
        }

        List<Job> jobs = jobMapper.selectList(wrapper);
        List<Map<String, Object>> list = new ArrayList<>(jobs.size());
        for (Job j : jobs) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("jobId", String.valueOf(j.getId()));
            row.put("title", j.getTitle());
            row.put("companyName", j.getCompanyName());
            row.put("location", j.getLocation());
            row.put("applicationStage", j.getApplicationStage());
            row.put("experienceRequired", j.getExperienceRequired());
            row.put("salaryOffer", j.getSalaryOffer());
            row.put("parseStatus", j.getParseStatus());
            row.put("nextActionAt", j.getNextActionAt() != null ? j.getNextActionAt().toString() : null);
            row.put("crmNotes", j.getCrmNotes());
            row.put("updatedAt", j.getUpdatedAt() != null ? j.getUpdatedAt().toString() : null);
            list.add(row);
        }
        return list;
    }

    @Override
    public Map<String, Object> getUserJobDetail(Long userId, Long jobId) {
        Job job = jobMapper.selectOne(new LambdaQueryWrapper<Job>()
                .eq(Job::getId, jobId)
                .eq(Job::getUserId, userId));
        if (job == null) {
            throw new BizException(ErrorCode.JOB_NOT_FOUND);
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("jobId", String.valueOf(job.getId()));
        map.put("title", job.getTitle());
        map.put("companyName", job.getCompanyName());
        map.put("location", job.getLocation());
        map.put("applicationStage", job.getApplicationStage());
        map.put("experienceRequired", job.getExperienceRequired());
        map.put("educationRequired", job.getEducationRequired());
        map.put("salaryOffer", job.getSalaryOffer());
        map.put("crmNotes", job.getCrmNotes());
        map.put("parseStatus", job.getParseStatus());
        map.put("rawContent", truncate(job.getRawContent(), 3500));
        map.put("structuredJson", truncate(job.getStructuredJson(), 2500));
        return map;
    }

    @Override
    public List<Map<String, Object>> listUserResumes(Long userId, Integer limit) {
        int safeLimit = clamp(limit, 5, 1, 10);
        List<Resume> resumes = resumeMapper.selectList(
                new LambdaQueryWrapper<Resume>()
                        .eq(Resume::getUserId, userId)
                        .orderByDesc(Resume::getUpdatedAt)
                        .last("LIMIT " + safeLimit));

        List<Map<String, Object>> list = new ArrayList<>(resumes.size());
        for (Resume r : resumes) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("resumeId", String.valueOf(r.getId()));
            row.put("name", r.getName());
            row.put("targetPosition", r.getTargetPosition());
            row.put("parseStatus", r.getParseStatus());
            row.put("summary", truncate(r.getSummary(), 800));
            row.put("structuredJson", truncate(r.getStructuredJson(), 2500));
            row.put("updatedAt", r.getUpdatedAt() != null ? r.getUpdatedAt().toString() : null);
            list.add(row);
        }
        return list;
    }

    @Override
    public Map<String, Object> getUserMistakes(Long userId, String masteryStatus, Integer limit) {
        int safeLimit = clamp(limit, 10, 1, 20);
        List<Interview> interviews = interviewMapper.selectList(
                new LambdaQueryWrapper<Interview>().eq(Interview::getUserId, userId));

        if (interviews.isEmpty()) {
            return Map.of("stats", Map.of("totalAnswered", 0, "weakCount", 0, "masteredCount", 0),
                    "mistakes", List.of());
        }

        Map<Long, String> titleByInterviewId = interviews.stream()
                .collect(Collectors.toMap(Interview::getId, i -> i.getTitle() != null ? i.getTitle() : "模拟面试"));

        List<InterviewQuestion> answered = questionMapper.selectList(
                new LambdaQueryWrapper<InterviewQuestion>()
                        .in(InterviewQuestion::getInterviewId, titleByInterviewId.keySet())
                        .isNotNull(InterviewQuestion::getScore)
                        .orderByAsc(InterviewQuestion::getScore)
                        .orderByDesc(InterviewQuestion::getAnsweredAt));

        long weakCount = answered.stream()
                .filter(q -> q.getScore() != null && q.getScore().compareTo(MASTERY_THRESHOLD) < 0)
                .count();

        String filter = masteryStatus == null ? "" : masteryStatus.trim().toUpperCase(Locale.ROOT);
        List<Map<String, Object>> filtered = filterMistakeQuestions(answered, titleByInterviewId, filter, safeLimit);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stats", calculateMistakeStats(answered, weakCount));
        result.put("mistakes", filtered);
        return result;
    }

    private Map<String, Object> calculateMistakeStats(List<InterviewQuestion> answered, long weakCount) {
        long masteredCount = answered.size() - weakCount;
        BigDecimal avgScore = answered.isEmpty() ? null : answered.stream()
                .map(InterviewQuestion::getScore)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(answered.size()), 1, RoundingMode.HALF_UP);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalAnswered", answered.size());
        stats.put("weakCount", weakCount);
        stats.put("masteredCount", masteredCount);
        stats.put("averageScore", avgScore);
        return stats;
    }

    private List<Map<String, Object>> filterMistakeQuestions(List<InterviewQuestion> answered,
                                                             Map<Long, String> titleByInterviewId,
                                                             String filter, int safeLimit) {
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (InterviewQuestion q : answered) {
            boolean isWeak = q.getScore().compareTo(MASTERY_THRESHOLD) < 0;
            if ("WEAK".equals(filter) && !isWeak) {
                continue;
            }
            if ("MASTERED".equals(filter) && isWeak) {
                continue;
            }
            if (filtered.size() >= safeLimit) {
                break;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("questionId", String.valueOf(q.getId()));
            item.put("interviewTitle", titleByInterviewId.get(q.getInterviewId()));
            item.put("questionType", q.getQuestionType());
            item.put("difficulty", q.getDifficulty());
            item.put("score", q.getScore());
            item.put("masteryStatus", isWeak ? "WEAK" : "MASTERED");
            item.put("question", truncate(q.getQuestion(), 500));
            item.put("expectedPoints", truncate(q.getExpectedPoints(), 600));
            filtered.add(item);
        }
        return filtered;
    }

    private Map<String, String> decryptHeadersQuietly(SysAgentTool tool) {
        if (!StringUtils.hasText(tool.getAuthHeadersCipher())) {
            return Map.of();
        }
        try {
            String plain = aesCipher.decrypt(tool.getAuthHeadersCipher());
            return objectMapper.readValue(plain, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("解密 Agent 工具 {} 的鉴权请求头失败：{}", tool.getCode(), e.getMessage());
            return Map.of();
        }
    }

    private static int clamp(Integer value, int defaultVal, int min, int max) {
        if (value == null) {
            return defaultVal;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
