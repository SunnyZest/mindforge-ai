package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.RecycleResourceType;
import com.zest.mindforgeai.common.query.SortSupport;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.JobMapper;
import com.zest.mindforgeai.mapper.JobEventMapper;
import com.zest.mindforgeai.mapper.JobSkillMapper;
import com.zest.mindforgeai.mapper.ResumeJobAnalysisMapper;
import com.zest.mindforgeai.mapper.ResumeMapper;
import com.zest.mindforgeai.pojo.dto.JobCreateDTO;
import com.zest.mindforgeai.pojo.dto.JobCrmUpdateDTO;
import com.zest.mindforgeai.pojo.dto.JobStageUpdateDTO;
import com.zest.mindforgeai.pojo.dto.JobUpdateDTO;
import com.zest.mindforgeai.pojo.entity.Job;
import com.zest.mindforgeai.pojo.entity.JobEvent;
import com.zest.mindforgeai.pojo.entity.JobSkill;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.entity.ResumeJobAnalysis;
import com.zest.mindforgeai.pojo.vo.JobDetailVO;
import com.zest.mindforgeai.pojo.vo.JobKanbanCardVO;
import com.zest.mindforgeai.pojo.vo.JobKanbanColumnVO;
import com.zest.mindforgeai.pojo.vo.JobKanbanStatsVO;
import com.zest.mindforgeai.pojo.vo.JobVO;
import com.zest.mindforgeai.pojo.vo.PageResultVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.JobService;
import com.zest.mindforgeai.service.RecycleBinService;
import com.zest.mindforgeai.service.support.job.JobKanbanQuery;
import com.zest.mindforgeai.service.support.job.JobParseCoordinator;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 职位 JD 服务实现
 *
 * @author crx
 * @since 2026-10-08
 */
@Slf4j
@Service
public class JobServiceImpl extends ServiceImpl<JobMapper, Job> implements JobService {

    /** 单页上限，防止前端传个超大 pageSize 拖垮数据库 */
    private static final long MAX_PAGE_SIZE = 100;

    private static final String PENDING = "PENDING";

    /** 允许前端排序的字段（白名单）—— MyBatis-Plus 的排序是拼 SQL 的，
     *  不在白名单里的字段一律 40001，绝不把它拼进 SQL。 */
    private static final Map<String, SFunction<Job, ?>> SORTABLE = Map.of(
            "title", Job::getTitle,
            "companyName", Job::getCompanyName,
            "createdAt", Job::getCreatedAt,
            "updatedAt", Job::getUpdatedAt);

    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final JobParseCoordinator jobParseCoordinator;
    private final JobKanbanQuery jobKanbanQuery;
    private final JobEventMapper jobEventMapper;
    private final JobSkillMapper jobSkillMapper;
    private final ResumeJobAnalysisMapper resumeJobAnalysisMapper;
    private final ResumeMapper resumeMapper;
    private final RecycleBinService recycleBinService;

    public JobServiceImpl(AuditService auditService,
                          ObjectMapper objectMapper,
                          JobParseCoordinator jobParseCoordinator,
                          JobKanbanQuery jobKanbanQuery,
                          JobEventMapper jobEventMapper,
                          JobSkillMapper jobSkillMapper,
                          ResumeJobAnalysisMapper resumeJobAnalysisMapper,
                          ResumeMapper resumeMapper,
                          RecycleBinService recycleBinService) {
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.jobParseCoordinator = jobParseCoordinator;
        this.jobKanbanQuery = jobKanbanQuery;
        this.jobEventMapper = jobEventMapper;
        this.jobSkillMapper = jobSkillMapper;
        this.resumeJobAnalysisMapper = resumeJobAnalysisMapper;
        this.resumeMapper = resumeMapper;
        this.recycleBinService = recycleBinService;
    }

    @Override
    public PageResultVO<JobVO> pageJobs(long page, long pageSize, String keyword,
                                       String sortBy, String sortOrder) {
        long safePage = Math.max(1, page);
        long safeSize = Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);

        String safeKeyword = SortSupport.escapeLike(keyword);
        LambdaQueryWrapper<Job> wrapper = new LambdaQueryWrapper<Job>()
                .eq(Job::getUserId, SecurityUtils.getUserId())
                // 关键词：职位名称 / 公司名称 任一匹配
                .and(StringUtils.hasText(safeKeyword), w -> w
                        .like(Job::getTitle, safeKeyword).or()
                        .like(Job::getCompanyName, safeKeyword));

        SortSupport.applyTo(wrapper, sortBy, sortOrder, SORTABLE, Job::getId, false);

        Page<Job> result = page(new Page<>(safePage, safeSize), wrapper);
        return PageResultVO.of(result, result.getRecords().stream().map(JobVO::of).toList());
    }

    @Override
    public JobDetailVO getDetail(Long id) {
        Job job = requireOwned(id);
        return JobDetailVO.of(job, parseStructuredJson(job.getStructuredJson()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JobVO create(JobCreateDTO dto) {
        Job job = new Job()
                .setUserId(SecurityUtils.getUserId())
                .setTitle(dto.getTitle())
                .setCompanyName(dto.getCompanyName())
                .setLocation(dto.getLocation())
                .setSourceUrl(dto.getSourceUrl())
                .setExperienceRequired(dto.getExperienceRequired())
                .setEducationRequired(dto.getEducationRequired())
                // 原始描述存进 raw_content —— 这是 AI 解析的输入
                .setRawContent(dto.getJobDescription())
                .setParseStatus(PENDING)
                .setStatus(1);
        save(job);

        log.info("创建职位 JD id={} title={}", job.getId(), job.getTitle());

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("title", job.getTitle());
        detail.put("companyName", job.getCompanyName());
        auditService.recordSuccess(AuditConstants.ACTION_JOB_CREATE,
                AuditConstants.RESOURCE_JOB, String.valueOf(job.getId()), detail);

        return JobVO.of(job);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JobVO update(Long id, JobUpdateDTO dto) {
        Job job = requireOwned(id);

        boolean contentChanged = dto.getJobDescription() != null
                && !dto.getJobDescription().equals(job.getRawContent());

        LambdaUpdateWrapper<Job> wrapper = buildJobUpdateWrapper(id, dto, contentChanged);
        update(wrapper);

        log.info("[method=update] 修改职位 JD id={} 正文变更={}", id, contentChanged);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("beforeTitle", job.getTitle());
        detail.put("afterTitle", dto.getTitle());
        detail.put("contentChanged", contentChanged);
        auditService.recordSuccess(AuditConstants.ACTION_JOB_UPDATE,
                AuditConstants.RESOURCE_JOB, String.valueOf(id), detail);

        return JobVO.of(getById(id));
    }

    private LambdaUpdateWrapper<Job> buildJobUpdateWrapper(Long id, JobUpdateDTO dto, boolean contentChanged) {
        LambdaUpdateWrapper<Job> wrapper = new LambdaUpdateWrapper<Job>()
                .eq(Job::getId, id)
                .set(dto.getTitle() != null, Job::getTitle, dto.getTitle())
                .set(dto.getCompanyName() != null, Job::getCompanyName, dto.getCompanyName())
                .set(dto.getLocation() != null, Job::getLocation, dto.getLocation())
                .set(dto.getSourceUrl() != null, Job::getSourceUrl, dto.getSourceUrl())
                .set(dto.getExperienceRequired() != null, Job::getExperienceRequired, dto.getExperienceRequired())
                .set(dto.getEducationRequired() != null, Job::getEducationRequired, dto.getEducationRequired())
                .set(dto.getJobDescription() != null, Job::getRawContent, dto.getJobDescription())
                .set(dto.getStatus() != null, Job::getStatus, dto.getStatus())
                .set(StringUtils.hasText(dto.getApplicationStage()), Job::getApplicationStage, dto.getApplicationStage())
                .set(dto.getSalaryOffer() != null, Job::getSalaryOffer, dto.getSalaryOffer())
                .set(dto.getNextActionAt() != null, Job::getNextActionAt, dto.getNextActionAt())
                .set(dto.getNextActionAt() == null && Boolean.TRUE.equals(dto.getClearNextActionAt()),
                        Job::getNextActionAt, null)
                .set(dto.getCrmNotes() != null, Job::getCrmNotes, dto.getCrmNotes())
                .set(Job::getUpdatedAt, LocalDateTime.now());

        if (dto.getLinkedResumeId() != null) {
            Long rid = StringUtils.hasText(dto.getLinkedResumeId()) ? Long.parseLong(dto.getLinkedResumeId().trim()) : null;
            wrapper.set(Job::getLinkedResumeId, rid);
        }

        if (contentChanged) {
            wrapper.set(Job::getParseStatus, PENDING)
                    .set(Job::getStructuredJson, null);
        }
        return wrapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        Job job = requireOwned(id);

        recycleBinService.put(RecycleResourceType.JOB, id,
                SecurityUtils.getUserId(), job.getTitle());

        removeById(id);
        cleanAssociatedJobResources(id, job.getTitle());

        auditService.recordSuccess(AuditConstants.ACTION_JOB_DELETE,
                AuditConstants.RESOURCE_JOB, String.valueOf(id),
                Map.of("title", job.getTitle()));
    }

    private void cleanAssociatedJobResources(Long id, String title) {
        int skills = jobSkillMapper.delete(new LambdaQueryWrapper<JobSkill>()
                .eq(JobSkill::getJobId, id));
        int analyses = resumeJobAnalysisMapper.delete(new LambdaQueryWrapper<ResumeJobAnalysis>()
                .eq(ResumeJobAnalysis::getJobId, id));
        int events = jobEventMapper.delete(new LambdaQueryWrapper<JobEvent>()
                .eq(JobEvent::getJobId, id));

        log.info("[method=delete] 删除职位关联资源 id={} title={}（清掉 {} 技能要求、{} 匹配分析、{} 日程）",
                id, title, skills, analyses, events);
    }

    @Override
    public JobDetailVO parse(Long id) {
        Job job = requireOwned(id);
        jobParseCoordinator.parse(job, SecurityUtils.getUserId());
        return getDetail(id);
    }

    /* ---------- 内部工具 ---------- */

    /**
     * 取职位并校验归属。
     * <p>
     * 不存在、或者存在但不属于当前用户，都抛 {@code JOB_NOT_FOUND} ——
     * <b>刻意不区分</b>：抛 403 等于告诉调用方「这个 id 是存在的，只是不归你」，
     * 相当于帮他确认了别人的数据范围。抛 404 什么都不泄漏。
     */
    private Job requireOwned(Long id) {
        Job job = getById(id);
        if (job == null || !job.getUserId().equals(SecurityUtils.getUserId())) {
            throw new BizException(ErrorCode.JOB_NOT_FOUND);
        }
        return job;
    }

    /** JSON 列 → JsonNode。内容损坏时返回 null 而不是让整个请求 500 */
    private JsonNode parseStructuredJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            log.warn("结构化数据不是合法 JSON，按未解析处理：{}", e.getMessage());
            return null;
        }
    }

    @Override
    public List<JobKanbanColumnVO> getKanbanBoard(String keyword) {
        return jobKanbanQuery.board(SecurityUtils.getUserId(), keyword);
    }

    @Override
    public JobKanbanStatsVO getKanbanStats() {
        return jobKanbanQuery.stats(SecurityUtils.getUserId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JobKanbanCardVO updateStage(Long id, JobStageUpdateDTO dto) {
        Job job = requireOwned(id);
        String stage = dto.getStage().trim().toUpperCase();
        job.setApplicationStage(stage);
        updateById(job);

        auditService.recordSuccess("JOB_STAGE_UPDATE",
                AuditConstants.RESOURCE_JOB, String.valueOf(id),
                Map.of("stage", stage));

        return jobKanbanQuery.card(job);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JobKanbanCardVO updateCrm(Long id, JobCrmUpdateDTO dto) {
        Job job = requireOwned(id);

        LambdaUpdateWrapper<Job> wrapper = buildCrmUpdateWrapper(id, job, dto);
        update(wrapper);

        auditService.recordSuccess("JOB_CRM_UPDATE",
                AuditConstants.RESOURCE_JOB, String.valueOf(id),
                Map.of("stage", job.getApplicationStage() == null ? "" : job.getApplicationStage()));

        return jobKanbanQuery.card(job);
    }

    private LambdaUpdateWrapper<Job> buildCrmUpdateWrapper(Long id, Job job, JobCrmUpdateDTO dto) {
        LambdaUpdateWrapper<Job> wrapper = new LambdaUpdateWrapper<Job>().eq(Job::getId, id);

        if (StringUtils.hasText(dto.getApplicationStage())) {
            job.setApplicationStage(dto.getApplicationStage().trim().toUpperCase());
            wrapper.set(Job::getApplicationStage, job.getApplicationStage());
        }
        if (dto.getLinkedResumeId() != null) {
            Long rid = resolveLinkedResumeId(dto.getLinkedResumeId());
            job.setLinkedResumeId(rid);
            wrapper.set(Job::getLinkedResumeId, rid);
        }
        if (dto.getSalaryOffer() != null) {
            job.setSalaryOffer(dto.getSalaryOffer().trim());
            wrapper.set(Job::getSalaryOffer, job.getSalaryOffer());
        }
        // ★ 优先级：nextActionAt 有值就写值，clearNextActionAt 只在它为空时生效
        if (dto.getNextActionAt() != null) {
            job.setNextActionAt(dto.getNextActionAt());
            wrapper.set(Job::getNextActionAt, job.getNextActionAt());
        } else if (Boolean.TRUE.equals(dto.getClearNextActionAt())) {
            job.setNextActionAt(null);
            wrapper.set(Job::getNextActionAt, null);
        }
        if (dto.getCrmNotes() != null) {
            job.setCrmNotes(dto.getCrmNotes().trim());
            wrapper.set(Job::getCrmNotes, job.getCrmNotes());
        }
        wrapper.set(Job::getUpdatedAt, LocalDateTime.now());
        return wrapper;
    }

    private Long resolveLinkedResumeId(String linkedResumeIdStr) {
        if (!StringUtils.hasText(linkedResumeIdStr)) {
            return null;
        }
        try {
            long rid = Long.parseLong(linkedResumeIdStr.trim());
            Resume resume = resumeMapper.selectById(rid);
            if (resume == null || !resume.getUserId().equals(SecurityUtils.getUserId())) {
                throw new BizException(ErrorCode.RESUME_NOT_FOUND, "所选简历不存在或不属于当前用户");
            }
            return rid;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "非法的简历 ID");
        }
    }

}
