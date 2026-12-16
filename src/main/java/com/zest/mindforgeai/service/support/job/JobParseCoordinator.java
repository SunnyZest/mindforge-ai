package com.zest.mindforgeai.service.support.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.client.ai.job.dto.JobParseRequest;
import com.zest.mindforgeai.client.ai.job.dto.JobParseResponse;
import com.zest.mindforgeai.client.ai.job.dto.JobParseSkill;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.JobMapper;
import com.zest.mindforgeai.mapper.JobSkillMapper;
import com.zest.mindforgeai.pojo.entity.Job;
import com.zest.mindforgeai.pojo.entity.JobSkill;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.AuditService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** JD 解析：状态流转、配额、AI 调用、结构化结果落库与失败留痕。 */
@Slf4j
@Component
public class JobParseCoordinator {

    private static final String PARSING = "PARSING";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILED = "FAILED";

    /** 与 job.error_message varchar(500) 对齐 */
    private static final int MAX_ERROR_LEN = 500;

    private final JobMapper jobMapper;
    private final JobSkillMapper jobSkillMapper;
    private final AiServiceClient aiServiceClient;
    private final AiQuotaService aiQuotaService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public JobParseCoordinator(JobMapper jobMapper,
                               JobSkillMapper jobSkillMapper,
                               AiServiceClient aiServiceClient,
                               AiQuotaService aiQuotaService,
                               AuditService auditService,
                               TransactionTemplate transactionTemplate) {
        this.jobMapper = jobMapper;
        this.jobSkillMapper = jobSkillMapper;
        this.aiServiceClient = aiServiceClient;
        this.aiQuotaService = aiQuotaService;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
    }

    public void parse(Job job, Long userId) {
        Long id = job.getId();
        if (!StringUtils.hasText(job.getRawContent())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "这个职位没有 JD 正文，无法解析");
        }
        // 并发保护：解析要等模型生成，这期间再点一次会起第二个调用 ——
        // 两次结果互相覆盖，还白烧一遍 token。
        if (PARSING.equals(job.getParseStatus())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "职位正在解析中，请稍候");
        }

        // ★ 先标 PARSING 并【独立提交】：共用一个事务的话中间态对外永远不可见。
        // 配额在进入 PARSING 之前扣：额度不足时不该把状态推到解析中再回落
        aiQuotaService.consume(AiQuotaScene.JOB_PARSE, userId);
        markParseStatus(id, PARSING, null);

        try {
            JobParseResponse data = aiServiceClient.parseJob(new JobParseRequest(
                    String.valueOf(userId),
                    String.valueOf(id),
                    job.getRawContent()));

            persistParsed(id, data);

            log.info("JD 解析成功 jobId={} 技能={} 项", id,
                    data.skills() == null ? 0 : data.skills().size());

            auditService.recordSuccess(AuditConstants.ACTION_JOB_PARSE,
                    AuditConstants.RESOURCE_JOB, String.valueOf(id),
                    Map.of("skills", data.skills() == null ? 0 : data.skills().size(),
                           "truncated", Boolean.TRUE.equals(data.truncated())));

        } catch (RuntimeException e) {
            // 失败留痕但不删上一次成功的结果：正文没变，旧结果依然有效
            markParseStatus(id, FAILED, toUserFacingParseError(e));
            log.error("JD 解析失败 jobId={}", id, e);
            throw e;
        }
    }

    /**
     * 把解析结果落库（一个事务）。
     * <p>
     * AI 调用不能包在事务里（会占着连接几十秒），但落库这几步必须原子。
     */
    private void persistParsed(Long id, JobParseResponse data) {
        JsonNode structured = data.structured();
        String structuredJson = structured == null ? null : structured.toString();

        // 经验和学历是派生数据，正文里没有（AI 返回 null）时保持原值，不覆盖成 null
        String experience = textOrNull(structured, "experienceRequired");
        String education = textOrNull(structured, "educationRequired");

        transactionTemplate.executeWithoutResult(tx -> {
            // 用 wrapper 而不是 updateById：后者忽略 null，清不掉上一次的 error_message
            jobMapper.update(null, new LambdaUpdateWrapper<Job>()
                    .eq(Job::getId, id)
                    .set(Job::getStructuredJson, structuredJson)
                    .set(experience != null, Job::getExperienceRequired, experience)
                    .set(education != null, Job::getEducationRequired, education)
                    .set(Job::getParseStatus, SUCCESS)
                    .set(Job::getErrorMessage, null)
                    .set(Job::getUpdatedAt, LocalDateTime.now()));

            // 技能全删全插：重新解析时必须清掉旧的，否则「上次识别、这次没有」会一直留着
            jobSkillMapper.delete(new LambdaQueryWrapper<JobSkill>()
                    .eq(JobSkill::getJobId, id));

            for (JobParseSkill skill : nullToEmpty(data.skills())) {
                if (!StringUtils.hasText(skill.name())) {
                    continue;
                }
                jobSkillMapper.insert(new JobSkill()
                        .setJobId(id)
                        .setSkillName(skill.name())
                        .setSkillType(skill.type())
                        .setRequiredLevel(skill.requiredLevel())
                        // 列是 tinyint，Python 给的是布尔；null 按加分项处理
                        .setRequired(Boolean.TRUE.equals(skill.required()) ? 1 : 0));
            }
        });
    }

    /** 只改解析状态；PARSING 是给前端轮询看的中间态，不能包进事务。 */
    private void markParseStatus(Long id, String status, String errorMessage) {
        jobMapper.update(null, new LambdaUpdateWrapper<Job>()
                .eq(Job::getId, id)
                .set(Job::getParseStatus, status)
                .set(Job::getErrorMessage, errorMessage)
                .set(Job::getUpdatedAt, LocalDateTime.now()));
    }

    private String toUserFacingParseError(RuntimeException e) {
        if (e instanceof BizException biz) {
            return truncateError(biz.getMessage());
        }
        // 其它异常的 message 可能带表名、SQL、路径，只把堆栈留在日志
        return "职位解析失败，请稍后重试；若持续失败请联系管理员";
    }

    private String truncateError(String message) {
        if (!StringUtils.hasText(message)) {
            return "解析失败（上游未提供原因）";
        }
        return message.length() > MAX_ERROR_LEN ? message.substring(0, MAX_ERROR_LEN) : message;
    }

    private String textOrNull(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}