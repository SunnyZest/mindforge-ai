package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeItem;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchItem;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseSkill;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.query.SortSupport;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.constant.RecycleResourceType;
import com.zest.mindforgeai.common.constant.UploadConstants;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.StorageProperties;
import com.zest.mindforgeai.mapper.ResumeMapper;
import com.zest.mindforgeai.mapper.ResumeJobAnalysisMapper;
import com.zest.mindforgeai.mapper.ResumeSkillMapper;
import com.zest.mindforgeai.pojo.dto.ResumeOptimizeDTO;
import com.zest.mindforgeai.pojo.dto.ResumeUpdateDTO;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.entity.ResumeJobAnalysis;
import com.zest.mindforgeai.pojo.entity.ResumeSkill;
import com.zest.mindforgeai.pojo.entity.SysFile;
import com.zest.mindforgeai.pojo.vo.JobDetailVO;
import com.zest.mindforgeai.pojo.vo.PageResultVO;
import com.zest.mindforgeai.pojo.vo.ResumeDetailVO;
import com.zest.mindforgeai.pojo.vo.ResumeOptimizeVO;
import com.zest.mindforgeai.pojo.vo.ResumeParsedVO;
import com.zest.mindforgeai.pojo.vo.ResumeVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.FileService;
import com.zest.mindforgeai.service.JobService;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import com.zest.mindforgeai.service.RecycleBinService;
import com.zest.mindforgeai.service.ResumeService;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 简历服务实现
 *
 * @author crx
 * @since 2026-10-08
 */
@Slf4j
@Service
public class ResumeServiceImpl extends ServiceImpl<ResumeMapper, Resume> implements ResumeService {

    /** 单页上限，防止前端传个超大 pageSize 拖垮数据库 */
    private static final long MAX_PAGE_SIZE = 100;

    private static final String PENDING = "PENDING";
    private static final String PARSING = "PARSING";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILED = "FAILED";

    /** 与 resume.name varchar(100) / target_position varchar(128) 对齐 */
    private static final int MAX_NAME_LEN = 100;
    private static final int MAX_TARGET_POSITION_LEN = 128;

    /** 与 resume.error_message varchar(500) 对齐 */
    private static final int MAX_ERROR_LEN = 500;

    /** 优化时允许指定的分析范围，对齐 Python 侧 {@code resume._ANALYZE_TARGETS} */
    private static final Set<String> ANALYZE_TARGETS = Set.of(
            "SUMMARY", "WORK_EXPERIENCE", "PROJECT_EXPERIENCE",
            "SKILLS", "EDUCATION", "OVERALL");

    /**
     * 简历优化结果缓存。
     * <p>
     * 优化是「只读建议」，同样的简历内容 + 同样的 target + 同样的 JD
     * 反复点「重新分析」结果不会变，但每次都要等 30~60 秒。
     * 用内容 hash 做 key：简历改了（采纳改写、重新上传）hash 自然变化，
     * 不需要手工失效；24 小时后自动过期，避免长期占内存。
     */
    private static final String OPTIMIZE_CACHE_PREFIX = "mf:resume:opt:v1:";
    private static final Duration OPTIMIZE_CACHE_TTL = Duration.ofHours(24);

    /** 允许前端排序的字段（白名单）—— MyBatis-Plus 的排序是拼 SQL 的，
     *  不在白名单里的字段一律 40001，绝不把它拼进 SQL。 */
    private static final Map<String, SFunction<Resume, ?>> SORTABLE = Map.of(
            "name", Resume::getName,
            "targetPosition", Resume::getTargetPosition,
            "createdAt", Resume::getCreatedAt,
            "updatedAt", Resume::getUpdatedAt);

    private final FileService fileService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final StorageProperties storageProperties;
    private final AiServiceClient aiServiceClient;
    private final ResumeSkillMapper resumeSkillMapper;
    private final ResumeJobAnalysisMapper resumeJobAnalysisMapper;
    private final JobService jobService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final TransactionTemplate transactionTemplate;
    private final RecycleBinService recycleBinService;
    private final StringRedisTemplate redis;
    private final AiQuotaService aiQuotaService;

    public ResumeServiceImpl(FileService fileService,
                             AuditService auditService,
                             ObjectMapper objectMapper,
                             StorageProperties storageProperties,
                             AiServiceClient aiServiceClient,
                             ResumeSkillMapper resumeSkillMapper,
                             ResumeJobAnalysisMapper resumeJobAnalysisMapper,
                             JobService jobService,
                             KnowledgeBaseService knowledgeBaseService,
                             TransactionTemplate transactionTemplate,
                             RecycleBinService recycleBinService,
                             StringRedisTemplate redis,
                             AiQuotaService aiQuotaService) {
        this.fileService = fileService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.storageProperties = storageProperties;
        this.aiServiceClient = aiServiceClient;
        this.resumeSkillMapper = resumeSkillMapper;
        this.resumeJobAnalysisMapper = resumeJobAnalysisMapper;
        this.jobService = jobService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.transactionTemplate = transactionTemplate;
        this.recycleBinService = recycleBinService;
        this.redis = redis;
        this.aiQuotaService = aiQuotaService;
    }

    @Override
    public PageResultVO<ResumeVO> pageResumes(long page, long pageSize, String keyword,
                                             String sortBy, String sortOrder) {
        long safePage = Math.max(1, page);
        long safeSize = Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);

        String safeKeyword = SortSupport.escapeLike(keyword);
        LambdaQueryWrapper<Resume> wrapper = new LambdaQueryWrapper<Resume>()
                .eq(Resume::getUserId, SecurityUtils.getUserId())
                // 关键词：简历名称 / 目标职位 任一匹配
                .and(StringUtils.hasText(safeKeyword), w -> w
                        .like(Resume::getName, safeKeyword).or()
                        .like(Resume::getTargetPosition, safeKeyword));

        SortSupport.applyTo(wrapper, sortBy, sortOrder, SORTABLE, Resume::getId, false);

        Page<Resume> result = page(new Page<>(safePage, safeSize), wrapper);

        // 一次性查出整页的文件记录，避免逐行查造成 N+1
        Map<Long, SysFile> fileMap = loadFiles(
                result.getRecords().stream().map(Resume::getFileId).toList());

        List<ResumeVO> records = result.getRecords().stream()
                .map(r -> ResumeVO.of(r, fileMap.get(r.getFileId())))
                .toList();

        return PageResultVO.of(result, records);
    }

    @Override
    public ResumeDetailVO getDetail(Long id) {
        Resume resume = requireOwned(id);
        return ResumeDetailVO.of(resume, loadFile(resume.getFileId()),
                parseStructuredJson(resume.getStructuredJson()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ResumeVO upload(MultipartFile file, String name, String targetPosition) {
        String originalName = file.getOriginalFilename();
        if (!StringUtils.hasText(originalName)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "文件名不能为空");
        }
        if (!UploadConstants.isAllowed(originalName, UploadConstants.RESUME_EXT)) {
            throw new BizException(ErrorCode.FILE_TYPE_UNSUPPORTED,
                    "只支持 PDF / DOCX / TXT / Markdown / HTML");
        }

        // 名称：不传就用原文件名。两者都可能超过 varchar(100)，
        // 超了直接截断 —— 简历名称只是给人看的标签，为它报错不值当。
        String resumeName = StringUtils.hasText(name) ? name : originalName;
        if (resumeName.length() > MAX_NAME_LEN) {
            resumeName = resumeName.substring(0, MAX_NAME_LEN);
        }
        if (targetPosition != null && targetPosition.length() > MAX_TARGET_POSITION_LEN) {
            throw new BizException(ErrorCode.PARAM_INVALID, "目标职位最长 128 个字符");
        }

        // 上传对象存储 + 落 sys_file（内含秒传）
        SysFile sysFile = fileService.upload(file, FileService.BIZ_RESUME);

        Resume resume = new Resume()
                .setUserId(SecurityUtils.getUserId())
                .setFileId(sysFile.getId())
                .setName(resumeName)
                .setTargetPosition(targetPosition)
                // 上传只负责把文件存下来。文本提取和结构化要用户显式触发解析
                // （POST /resumes/{id}/parse）—— 那是个几十秒的慢接口，
                // 塞进上传请求里会让「上传」这个动作变得不可预期。
                .setParseStatus(PENDING)
                .setStatus(1);
        save(resume);

        log.info("简历上传成功 resumeId={} name={} fileName={} size={}",
                resume.getId(), resumeName, originalName, sysFile.getFileSize());

        auditService.recordSuccess(AuditConstants.ACTION_RESUME_CREATE,
                AuditConstants.RESOURCE_RESUME, String.valueOf(resume.getId()),
                Map.of("name", resumeName,
                       "fileName", originalName,
                       "fileSize", sysFile.getFileSize()));

        return ResumeVO.of(resume, sysFile);
    }

    @Override
    public ResumeParsedVO getParsed(Long id) {
        Resume resume = requireOwned(id);
        return ResumeParsedVO.of(resume, parseStructuredJson(resume.getStructuredJson()));
    }

    @Override
    public ResumeOptimizeVO optimize(Long id, ResumeOptimizeDTO dto) {
        Resume resume = requireOwned(id);

        // 优化是「读原文 → 给建议」，所以原文必须先有 —— 它由解析产生。
        // ⚠️ 这里【不自动触发解析】：解析是几十秒的慢接口，偷偷串进来会让
        //    这个请求的耗时变得完全不可预期（用户点「优化」却等了两分半），
        //    而且失败时该报哪个错也说不清了。
        if (!StringUtils.hasText(resume.getRawContent())) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "这份简历还没有解析过，请先解析再优化");
        }

        String target = normalizeTarget(dto == null ? null : dto.getTarget());
        String jobText = resolveJobText(dto == null ? null : dto.getJobId());
        String systemKbIds = knowledgeBaseService.resolveDualTrackKbIds(null);

        // 先查缓存：同样的简历内容 + target + JD，结果不会变。
        // 命中时既省掉 30~60 秒的模型生成，也省掉前面的智库检索。
        String cacheKey = buildOptimizeCacheKey(
                SecurityUtils.getUserId(), resume.getRawContent(), target, jobText, systemKbIds);
        ResumeOptimizeVO cached = readOptimizeCache(cacheKey, id);
        if (cached != null) {
            log.info("简历优化命中缓存 resumeId={} target={} withJob={}",
                    id, target, StringUtils.hasText(jobText));
            auditService.recordSuccess(AuditConstants.ACTION_RESUME_OPTIMIZE,
                    AuditConstants.RESOURCE_RESUME, String.valueOf(id),
                    Map.of("itemCount", cached.getItems() == null ? 0 : cached.getItems().size(),
                           "needsFactCount", cached.getNeedsFactCount() == null
                                   ? Integer.valueOf(0) : cached.getNeedsFactCount(),
                           "withJob", StringUtils.hasText(jobText),
                           "cached", true));
            return cached;
        }

        aiQuotaService.consume(AiQuotaScene.RESUME_OPTIMIZE, SecurityUtils.getUserId());
        ResumeAnalyzeResponse data = aiServiceClient.analyzeResume(new ResumeAnalyzeRequest(
                String.valueOf(SecurityUtils.getUserId()),
                String.valueOf(id),
                resume.getRawContent(),
                jobText,
                target,
                systemKbIds));

        ResumeOptimizeVO vo = toOptimizeVO(id, data);
        writeOptimizeCache(cacheKey, vo);

        log.info("简历优化 resumeId={} 建议={} 条（待补事实 {} 条）对照JD={}",
                id, vo.getItems().size(), vo.getNeedsFactCount(),
                StringUtils.hasText(jobText));

        // 虽然一行业务数据都不写，但它烧了 token —— 留痕是为了能回答
        // 「这个月的 AI 调用是谁点的」（同简历解析）。
        auditService.recordSuccess(AuditConstants.ACTION_RESUME_OPTIMIZE,
                AuditConstants.RESOURCE_RESUME, String.valueOf(id),
                Map.of("itemCount", vo.getItems().size(),
                       "needsFactCount", vo.getNeedsFactCount(),
                       "withJob", StringUtils.hasText(jobText),
                       "cached", false));

        return vo;
    }

    /** 优化结果缓存 key：用户 + 简历原文/目标/JD/知识库的 hash。 */
    private String buildOptimizeCacheKey(Long userId, String rawContent, String target,
                                         String jobText, String kbIds) {
        String seed = String.join("\u0001",
                target == null ? "" : target,
                jobText == null ? "" : jobText,
                kbIds == null ? "" : kbIds,
                rawContent == null ? "" : rawContent);
        return OPTIMIZE_CACHE_PREFIX + userId + ":" + sha256Hex(seed);
    }

    private String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // 算法一定存在，真出问题就退回 hashCode —— 缓存失效而已，不能影响主流程
            return Integer.toHexString(text.hashCode());
        }
    }

    private ResumeOptimizeVO readOptimizeCache(String key, Long resumeId) {
        try {
            String json = redis.opsForValue().get(key);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            ResumeOptimizeVO vo = objectMapper.readValue(json, ResumeOptimizeVO.class);
            // 缓存里可能是旧结构，缺关键字段就当未命中
            if (vo == null || vo.getItems() == null) {
                return null;
            }
            vo.setResumeId(String.valueOf(resumeId));
            vo.setCached(true);
            return vo;
        } catch (Exception e) {
            log.warn("读取简历优化缓存失败，按未命中处理 key={}", key, e);
            return null;
        }
    }

    private void writeOptimizeCache(String key, ResumeOptimizeVO vo) {
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(vo), OPTIMIZE_CACHE_TTL);
        } catch (Exception e) {
            log.warn("写入简历优化缓存失败（不影响本次结果） key={}", key, e);
        }
    }

    @Override
    public ResumeParsedVO parse(Long id) {
        Resume resume = requireOwned(id);
        ParsableFile parsable = validateResumeFileForParse(resume);

        aiQuotaService.consume(AiQuotaScene.RESUME_PARSE, SecurityUtils.getUserId());
        markParseStatus(id, PARSING, null);

        try {
            ResumeParseResponse data = executeAiParse(id, parsable.file(), parsable.fileType(), resume.getTargetPosition());
            persistParsed(id, data);

            log.info("[method=parse] 简历解析成功 resumeId={} 技能={} 项 文本截断={}",
                    id, data.skills() == null ? 0 : data.skills().size(),
                    Boolean.TRUE.equals(data.truncated()));

            auditService.recordSuccess(AuditConstants.ACTION_RESUME_PARSE,
                    AuditConstants.RESOURCE_RESUME, String.valueOf(id),
                    Map.of("skills", data.skills() == null ? 0 : data.skills().size(),
                           "truncated", Boolean.TRUE.equals(data.truncated())));

        } catch (RuntimeException e) {
            markParseStatus(id, FAILED, toUserFacingParseError(e));
            log.error("[method=parse] 简历解析失败 resumeId={}", id, e);
            throw e;
        }

        return getParsed(id);
    }

    private record ParsableFile(SysFile file, String fileType) {}

    private ParsableFile validateResumeFileForParse(Resume resume) {
        if (resume.getFileId() == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "这份简历没有原始文件，无法解析");
        }
        if (PARSING.equals(resume.getParseStatus())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "简历正在解析中，请稍候");
        }

        SysFile file = loadFile(resume.getFileId());
        if (file == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND, "简历的原始文件记录已不存在");
        }

        String fileType = UploadConstants.extensionOf(file.getOriginalName()).toUpperCase();
        if (!UploadConstants.RESUME_EXT.contains(fileType.toLowerCase())) {
            throw new BizException(ErrorCode.FILE_TYPE_UNSUPPORTED, "不支持的文件类型：" + fileType);
        }
        return new ParsableFile(file, fileType);
    }

    private ResumeParseResponse executeAiParse(Long resumeId, SysFile file, String fileType, String targetPosition) {
        return aiServiceClient.parseResume(new ResumeParseRequest(
                String.valueOf(SecurityUtils.getUserId()),
                String.valueOf(resumeId),
                fileService.downloadUrl(file),
                fileType,
                targetPosition));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ResumeDetailVO update(Long id, ResumeUpdateDTO dto) {
        Resume resume = requireOwned(id);
        if (dto == null) {
            return getDetail(id);
        }

        LambdaUpdateWrapper<Resume> wrapper = new LambdaUpdateWrapper<Resume>()
                .eq(Resume::getId, id)
                .set(Resume::getUpdatedAt, LocalDateTime.now());

        if (StringUtils.hasText(dto.getName())) {
            String trimmed = dto.getName().trim();
            wrapper.set(Resume::getName, trimmed.length() > MAX_NAME_LEN
                    ? trimmed.substring(0, MAX_NAME_LEN) : trimmed);
        }
        if (dto.getTargetPosition() != null) {
            String tp = dto.getTargetPosition().trim();
            wrapper.set(Resume::getTargetPosition, tp.isEmpty() ? null : tp);
        }
        if (dto.getSummary() != null) {
            wrapper.set(Resume::getSummary, dto.getSummary().trim());
        }
        if (dto.getRawContent() != null) {
            wrapper.set(Resume::getRawContent, dto.getRawContent());
        }
        if (dto.getStructuredJson() != null) {
            wrapper.set(Resume::getStructuredJson, dto.getStructuredJson().toString());
        }

        update(wrapper);

        log.info("简历内容更新 resumeId={} userId={}", id, resume.getUserId());
        return getDetail(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        Resume resume = requireOwned(id);

        // ★ 必须在物理删之前登记回收站：put 会让 ResumeRecycleHandler 采集
        //   resume_skill / resume_job_analysis 的快照。删完再调只能采到空集合。
        recycleBinService.put(RecycleResourceType.RESUME, id,
                SecurityUtils.getUserId(), resume.getName());

        // ① 逻辑删除 resume（MP 自动设 deleted = 1）
        removeById(id);

        // ② 技能和匹配分析【物理删】—— 这两张表都没有 deleted 列。
        //    本项目所有表都没有外键，所以必须手动清，而且要和删除写在同一个事务里
        //    （清一半会留下孤儿数据）。匹配分析引用着 resumeId，简历没了它就没意义了。
        int skills = resumeSkillMapper.delete(new LambdaQueryWrapper<ResumeSkill>()
                .eq(ResumeSkill::getResumeId, id));
        int analyses = resumeJobAnalysisMapper.delete(new LambdaQueryWrapper<ResumeJobAnalysis>()
                .eq(ResumeJobAnalysis::getResumeId, id));

        // ③ 逻辑删除 sys_file —— 必须走 softDelete 而不是 removeById，
        //    因为清理任务靠 deleted_at 算恢复窗口，MP 不会写这个字段
        SysFile sysFile = loadFile(resume.getFileId());
        if (sysFile != null) {
            fileService.softDelete(sysFile);
        }

        // ⚠️ 不动 OSS 对象 —— 留恢复窗口，到期由 FilePurgeTask 判断引用计数后清理
        int retentionDays = storageProperties.getRetentionDays();
        log.info("删除简历 resumeId={} name={}（连带清掉 {} 项技能、{} 条匹配分析；OSS 对象保留 {} 天）",
                id, resume.getName(), skills, analyses, retentionDays);

        auditService.recordSuccess(AuditConstants.ACTION_RESUME_DELETE,
                AuditConstants.RESOURCE_RESUME, String.valueOf(id),
                Map.of("name", resume.getName(),
                       "ossRetentionDays", retentionDays));
    }

    /* ---------- 内部工具 ---------- */

    /**
     * 取简历并校验归属。
     * <p>
     * 不存在、或者存在但不属于当前用户，都抛 {@code RESUME_NOT_FOUND} ——
     * <b>刻意不区分</b>：抛 403 等于告诉调用方「这个 id 存在，只是不归你」，
     * 相当于帮他确认了别人的数据范围。抛 404 什么都不泄漏。
     */
    private Resume requireOwned(Long id) {
        Resume resume = getById(id);
        if (resume == null || !resume.getUserId().equals(SecurityUtils.getUserId())) {
            throw new BizException(ErrorCode.RESUME_NOT_FOUND);
        }
        return resume;
    }

    /** 单个文件记录，id 为空或查不到都返回 null */
    private SysFile loadFile(Long fileId) {
        return fileId == null ? null : fileService.getById(fileId);
    }

    /**
     * 批量查文件记录，返回 fileId → SysFile 的映射。
     * <p>
     * ⚠️ <b>空集合必须用 {@link Collections#emptyMap()}，不能用 {@code Map.of()}</b>：
     * {@code Map.of()} 返回的是不可变 Map，它的 {@code get(null)} 会直接抛
     * NullPointerException（不可变集合禁止 null 键，连查询都不行）。
     * 而调用方是 {@code fileMap.get(resume.getFileId())} —— 简历的 {@code file_id}
     * 允许为空（表注释写了「手工录入时为空」），一旦碰上就是整页 500。
     * <p>
     * 这个问题是 2026-10-30 本地压测用「file_id 为 NULL」的造数跑出来的：
     * 列表接口 500 了 500 次，堆栈落在 {@code pageResumes} 的 map 调用上。
     */
    private Map<Long, SysFile> loadFiles(List<Long> fileIds) {
        List<Long> ids = fileIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return fileService.listByIds(ids).stream()
                .collect(Collectors.toMap(SysFile::getId, Function.identity(), (a, b) -> a));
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

    /**
     * 把解析结果落库（一个事务）。
     * <p>
     * <b>为什么用 {@link TransactionTemplate} 而不是 {@code @Transactional}</b>：
     * <ul>
     *   <li>整个 {@link #parse} 不能包事务 —— AI 调用要几十秒，
     *       事务会一直占着数据库连接（连接池会被拖垮）</li>
     *   <li>但「更新 resume + 重写技能」必须原子 —— 只成一半会留下
     *       「有结构化数据、技能表却是空的」这种自相矛盾的状态</li>
     *   <li>而在类内部直接调 {@code this.xxx()} 上的 {@code @Transactional}
     *       不走 Spring 代理、不生效，所以这里显式用 TransactionTemplate</li>
     * </ul>
     */
    private void persistParsed(Long id, ResumeParseResponse data) {
        String structuredJson = data.structured() == null ? null : data.structured().toString();

        transactionTemplate.executeWithoutResult(tx -> {
            // ⚠️ 用 LambdaUpdateWrapper 而不是 updateById：
            //    updateById 默认忽略 null 字段，清不掉上一次失败留下的 error_message
            update(new LambdaUpdateWrapper<Resume>()
                    .eq(Resume::getId, id)
                    .set(Resume::getRawContent, data.rawText())
                    .set(Resume::getSummary, data.summary())
                    .set(Resume::getStructuredJson, structuredJson)
                    .set(Resume::getParseStatus, SUCCESS)
                    .set(Resume::getErrorMessage, null)
                    .set(Resume::getUpdatedAt, LocalDateTime.now()));

            // 技能：全删全插。resume_skill 没有 deleted 列，只能物理删。
            // 重新解析时旧技能必须清掉 —— 否则「上次识别出、这次没识别出」的技能
            // 会一直留在表里，后面按技能匹配 JD 时会多算出匹配项。
            resumeSkillMapper.delete(new LambdaQueryWrapper<ResumeSkill>()
                    .eq(ResumeSkill::getResumeId, id));

            for (ResumeParseSkill skill : nullToEmpty(data.skills())) {
                if (!StringUtils.hasText(skill.name())) {
                    continue;
                }
                resumeSkillMapper.insert(new ResumeSkill()
                        .setResumeId(id)
                        .setSkillName(skill.name())
                        .setSkillType(skill.type())
                        .setProficiency(skill.proficiency())
                        .setYearsExperience(toDecimal(skill.years())));
            }
        });
    }

    /**
     * 只改解析状态（和失败原因）。
     * <p>
     * ⚠️ 刻意<b>不加 {@code @Transactional}</b>：它要立刻对外可见。
     * {@code PARSING} 是给前端轮询看的中间态，包进事务就等于没写。
     */
    private void markParseStatus(Long id, String status, String errorMessage) {
        update(new LambdaUpdateWrapper<Resume>()
                .eq(Resume::getId, id)
                .set(Resume::getParseStatus, status)
                .set(Resume::getErrorMessage, errorMessage)
                .set(Resume::getUpdatedAt, LocalDateTime.now()));
    }

    /** 失败原因截断到列宽。完整信息在服务日志里，这里只留给人看的一句 */
    private String truncateError(String message) {
        if (!StringUtils.hasText(message)) {
            return "解析失败（上游未提供原因）";
        }
        return message.length() > MAX_ERROR_LEN ? message.substring(0, MAX_ERROR_LEN) : message;
    }

    /**
     * 解析失败原因 → 可安全展示给用户的文案。
     * <p>
     * 只有 {@link BizException} 的 message 是「我们自己写的、面向用户的话」，可以落库；
     * 其它运行时异常（NPE、MyBatis、Jackson、IO…）的 message 可能带表名、字段名、
     * 文件路径甚至 SQL 片段，一律替换成通用文案。完整堆栈仍然只进日志。
     */
    private String toUserFacingParseError(RuntimeException e) {
        if (e instanceof BizException biz) {
            return truncateError(biz.getMessage());
        }
        return "简历解析失败，请稍后重试；若持续失败请联系管理员";
    }

    /**
     * Double → BigDecimal。
     * <p>
     * 用 {@code valueOf} 而不是 {@code new BigDecimal(double)} ——
     * 后者会把 3.5 变成 3.500000000000000444089209850062616169452667236328125。
     * 列是 decimal(4,1)，写进去再读出来就不是原来那个数了。
     */
    private BigDecimal toDecimal(Double value) {
        return value == null ? null : BigDecimal.valueOf(value);
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    /**
     * 校验并归一化分析范围。
     * <p>
     * 不在白名单里的值<b>报错</b>而不是静默忽略 —— 这个参数是用户在界面上选的，
     * 传错了说明前端和这里的取值对不上。静默按「整体」处理会让这个不一致一直藏着。
     */
    private String normalizeTarget(String target) {
        if (!StringUtils.hasText(target)) {
            return null;        // 空 = 整体，交给 Python 走它自己的默认
        }
        String upper = target.trim().toUpperCase();
        if (!ANALYZE_TARGETS.contains(upper)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的分析范围：" + target);
        }
        return upper;
    }

    /**
     * 取目标岗位的 JD 原文，没传 jobId 就返回 null（= 按通用标准评）。
     * <p>
     * 走 {@link JobService#getDetail(Long)} 而不是直接查库：归属校验
     * （不是自己的 → 404）在那边已经做好了，这里再来一遍既重复又容易漏。
     */
    private String resolveJobText(String jobId) {
        if (!StringUtils.hasText(jobId)) {
            return null;
        }
        JobDetailVO job = jobService.getDetail(parseId(jobId));
        if (!StringUtils.hasText(job.getRawContent())) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "目标职位还没有解析过，请先解析再优化");
        }
        return job.getRawContent();
    }

    /** 前端传的 id 是字符串（避免 JS 精度丢失），格式不对按参数错误报而不是 500 */
    private Long parseId(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "id 格式不正确：" + value);
        }
    }

    /** AI 返回的报文 → 对外 VO */
    private ResumeOptimizeVO toOptimizeVO(Long resumeId, ResumeAnalyzeResponse data) {
        List<ResumeOptimizeVO.OptimizeItem> items = nullToEmpty(data.items()).stream()
                .map(src -> {
                    boolean needsFact = Boolean.TRUE.equals(src.needsFact());

                    ResumeOptimizeVO.OptimizeItem item = new ResumeOptimizeVO.OptimizeItem();
                    item.setTarget(src.target());
                    item.setOriginal(src.original());
                    item.setIssue(src.issue());
                    item.setSuggestion(src.suggestion());
                    // ★ 再兜一道：needsFact 为真时绝不把 rewritten 透出去。
                    //   Python 侧已经强制清空了（resume.py 的 _normalize_analysis），
                    //   这里再挡一次是因为代价不对称 —— 多写两行 vs.
                    //   让用户拿到一段编造的经历、面试时被追问两句就露馅。
                    item.setRewritten(needsFact ? null : src.rewritten());
                    item.setNeedsFact(needsFact);
                    item.setMissingFact(needsFact ? src.missingFact() : null);
                    return item;
                })
                .toList();

        ResumeOptimizeVO vo = new ResumeOptimizeVO();
        vo.setResumeId(String.valueOf(resumeId));
        vo.setOverallScore(data.overallScore());
        vo.setSummary(data.summary());
        vo.setHighlights(nullToEmpty(data.highlights()));
        vo.setItems(items);
        vo.setNeedsFactCount((int) items.stream()
                .filter(i -> Boolean.TRUE.equals(i.getNeedsFact()))
                .count());
        vo.setTruncated(data.truncated());
        return vo;
    }
}
