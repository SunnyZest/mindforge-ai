package com.zest.mindforgeai.service.support.resume;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeResponse;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.pojo.dto.ResumeOptimizeDTO;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.vo.JobDetailVO;
import com.zest.mindforgeai.pojo.vo.ResumeOptimizeVO;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.JobService;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 简历优化：范围校验、目标 JD、结果缓存、AI 分析与 VO 组装。 */
@Slf4j
@Component
public class ResumeOptimizeCoordinator {

    /** 优化时允许指定的分析范围，对齐 Python 侧 {@code resume._ANALYZE_TARGETS} */
    private static final Set<String> ANALYZE_TARGETS = Set.of(
            "SUMMARY", "WORK_EXPERIENCE", "PROJECT_EXPERIENCE",
            "SKILLS", "EDUCATION", "OVERALL");

    /**
     * 优化结果缓存。
     * <p>
     * 优化是「只读建议」，同样内容 + target + JD 结果不会变，
     * 用内容 hash 做 key，简历一改 hash 自然变化；24 小时自动过期。
     */
    private static final String OPTIMIZE_CACHE_PREFIX = "mf:resume:opt:v1:";
    private static final Duration OPTIMIZE_CACHE_TTL = Duration.ofHours(24);

    private final AiServiceClient aiServiceClient;
    private final AiQuotaService aiQuotaService;
    private final JobService jobService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final AuditService auditService;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public ResumeOptimizeCoordinator(AiServiceClient aiServiceClient,
                                     AiQuotaService aiQuotaService,
                                     JobService jobService,
                                     KnowledgeBaseService knowledgeBaseService,
                                     AuditService auditService,
                                     StringRedisTemplate redis,
                                     ObjectMapper objectMapper) {
        this.aiServiceClient = aiServiceClient;
        this.aiQuotaService = aiQuotaService;
        this.jobService = jobService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.auditService = auditService;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public ResumeOptimizeVO optimize(Resume resume, ResumeOptimizeDTO dto, Long userId) {
        Long id = resume.getId();

        // 优化是「读原文 → 给建议」，原文必须先有；不自动触发几十秒的解析
        if (!StringUtils.hasText(resume.getRawContent())) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "这份简历还没有解析过，请先解析再优化");
        }

        String target = normalizeTarget(dto == null ? null : dto.getTarget());
        String jobText = resolveJobText(dto == null ? null : dto.getJobId());
        String systemKbIds = knowledgeBaseService.resolveDualTrackKbIds(null);

        // 先查缓存：命中既省模型生成，也省智库检索
        String cacheKey = buildOptimizeCacheKey(userId, resume.getRawContent(), target, jobText, systemKbIds);
        ResumeOptimizeVO cached = readOptimizeCache(cacheKey, id);
        if (cached != null) {
            log.info("简历优化命中缓存 resumeId={} target={} withJob={}",
                    id, target, StringUtils.hasText(jobText));
            auditOptimize(id, cached, jobText, true);
            return cached;
        }

        aiQuotaService.consume(AiQuotaScene.RESUME_OPTIMIZE, userId);
        ResumeAnalyzeResponse data = aiServiceClient.analyzeResume(new ResumeAnalyzeRequest(
                String.valueOf(userId),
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

        auditOptimize(id, vo, jobText, false);
        return vo;
    }

    private void auditOptimize(Long resumeId, ResumeOptimizeVO vo, String jobText, boolean cached) {
        // 虽然不写业务数据，但烧了 token —— 留痕才能回答「这个月 AI 调用是谁点的」
        auditService.recordSuccess(AuditConstants.ACTION_RESUME_OPTIMIZE,
                AuditConstants.RESOURCE_RESUME, String.valueOf(resumeId),
                Map.of("itemCount", vo.getItems() == null ? 0 : vo.getItems().size(),
                       "needsFactCount", vo.getNeedsFactCount() == null
                               ? Integer.valueOf(0) : vo.getNeedsFactCount(),
                       "withJob", StringUtils.hasText(jobText),
                       "cached", cached));
    }

    /** 优化结果缓存 key：用户 + 简历原文/目标/JD/知识库的 hash。 */
    private String buildOptimizeCacheKey(Long userId, String rawContent, String target,
                                         String jobText, String kbIds) {
        String seed = String.join("",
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
            // 算法一定存在；真出问题就退回 hashCode，只影响缓存命中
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

    /**
     * 校验并归一化分析范围。
     * <p>
     * 不在白名单里的值报错而不是静默忽略 —— 这个参数是用户选的，
     * 传错说明前端和这里的取值对不上，静默按「整体」处理会把问题藏起来。
     */
    private String normalizeTarget(String target) {
        if (!StringUtils.hasText(target)) {
            return null;
        }
        String upper = target.trim().toUpperCase();
        if (!ANALYZE_TARGETS.contains(upper)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的分析范围：" + target);
        }
        return upper;
    }

    /** 目标岗位 JD；没传 jobId 返回 null。归属校验由 JobService.getDetail 负责。 */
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

    /** 前端传的 id 是字符串（避免 JS 精度丢失），格式不对按参数错误报。 */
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
                    // needsFact 为真时绝不透出 rewritten：宁可少给建议，也不能给编造的经历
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

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}