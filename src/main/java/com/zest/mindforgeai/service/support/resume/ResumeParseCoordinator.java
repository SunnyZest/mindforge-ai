package com.zest.mindforgeai.service.support.resume;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseSkill;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.constant.UploadConstants;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.ResumeMapper;
import com.zest.mindforgeai.mapper.ResumeSkillMapper;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.entity.ResumeSkill;
import com.zest.mindforgeai.pojo.entity.SysFile;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.FileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 简历解析：文件校验、PARSING 中间态、AI 提取、结构化落库与失败留痕。 */
@Slf4j
@Component
public class ResumeParseCoordinator {

    private static final String PARSING = "PARSING";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILED = "FAILED";

    /** 与 resume.error_message varchar(500) 对齐 */
    private static final int MAX_ERROR_LEN = 500;

    private final ResumeMapper resumeMapper;
    private final ResumeSkillMapper resumeSkillMapper;
    private final FileService fileService;
    private final AiServiceClient aiServiceClient;
    private final AiQuotaService aiQuotaService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public ResumeParseCoordinator(ResumeMapper resumeMapper,
                                  ResumeSkillMapper resumeSkillMapper,
                                  FileService fileService,
                                  AiServiceClient aiServiceClient,
                                  AiQuotaService aiQuotaService,
                                  AuditService auditService,
                                  TransactionTemplate transactionTemplate) {
        this.resumeMapper = resumeMapper;
        this.resumeSkillMapper = resumeSkillMapper;
        this.fileService = fileService;
        this.aiServiceClient = aiServiceClient;
        this.aiQuotaService = aiQuotaService;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
    }

    public void parse(Resume resume, Long userId) {
        Long id = resume.getId();
        ParsableFile parsable = validateFile(resume);

        aiQuotaService.consume(AiQuotaScene.RESUME_PARSE, userId);
        markParseStatus(id, PARSING, null);

        try {
            ResumeParseResponse data = executeAiParse(id, parsable.file(),
                    parsable.fileType(), resume.getTargetPosition(), userId);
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
    }

    private record ParsableFile(SysFile file, String fileType) {}

    private ParsableFile validateFile(Resume resume) {
        if (resume.getFileId() == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "这份简历没有原始文件，无法解析");
        }
        if (PARSING.equals(resume.getParseStatus())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "简历正在解析中，请稍候");
        }

        SysFile file = fileService.getById(resume.getFileId());
        if (file == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND, "简历的原始文件记录已不存在");
        }

        String fileType = UploadConstants.extensionOf(file.getOriginalName()).toUpperCase();
        if (!UploadConstants.RESUME_EXT.contains(fileType.toLowerCase())) {
            throw new BizException(ErrorCode.FILE_TYPE_UNSUPPORTED, "不支持的文件类型：" + fileType);
        }
        return new ParsableFile(file, fileType);
    }

    private ResumeParseResponse executeAiParse(Long resumeId, SysFile file, String fileType,
                                               String targetPosition, Long userId) {
        return aiServiceClient.parseResume(new ResumeParseRequest(
                String.valueOf(userId),
                String.valueOf(resumeId),
                fileService.downloadUrl(file),
                fileType,
                targetPosition));
    }

    /**
     * 解析结果落库（一个事务）。
     * <p>
     * AI 调用不能包事务（会占着连接几十秒），但「更新 resume + 重写技能」必须原子。
     */
    private void persistParsed(Long id, ResumeParseResponse data) {
        String structuredJson = data.structured() == null ? null : data.structured().toString();

        transactionTemplate.executeWithoutResult(tx -> {
            // 用 wrapper 而不是 updateById：后者忽略 null，清不掉上一次的 error_message
            resumeMapper.update(null, new LambdaUpdateWrapper<Resume>()
                    .eq(Resume::getId, id)
                    .set(Resume::getRawContent, data.rawText())
                    .set(Resume::getSummary, data.summary())
                    .set(Resume::getStructuredJson, structuredJson)
                    .set(Resume::getParseStatus, SUCCESS)
                    .set(Resume::getErrorMessage, null)
                    .set(Resume::getUpdatedAt, LocalDateTime.now()));

            // 技能全删全插：重新解析时必须清掉旧的，否则「上次识别、这次没有」会一直留着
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

    /** 只改解析状态；PARSING 要立刻对外可见，不能包事务。 */
    private void markParseStatus(Long id, String status, String errorMessage) {
        resumeMapper.update(null, new LambdaUpdateWrapper<Resume>()
                .eq(Resume::getId, id)
                .set(Resume::getParseStatus, status)
                .set(Resume::getErrorMessage, errorMessage)
                .set(Resume::getUpdatedAt, LocalDateTime.now()));
    }

    private String toUserFacingParseError(RuntimeException e) {
        if (e instanceof BizException biz) {
            return truncateError(biz.getMessage());
        }
        return "简历解析失败，请稍后重试；若持续失败请联系管理员";
    }

    private String truncateError(String message) {
        if (!StringUtils.hasText(message)) {
            return "解析失败（上游未提供原因）";
        }
        return message.length() > MAX_ERROR_LEN ? message.substring(0, MAX_ERROR_LEN) : message;
    }

    /** 用 valueOf 而不是 new BigDecimal(double)，避免 3.5 变成 3.5000000000000004。 */
    private BigDecimal toDecimal(Double value) {
        return value == null ? null : BigDecimal.valueOf(value);
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}