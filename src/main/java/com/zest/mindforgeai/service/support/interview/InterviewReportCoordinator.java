package com.zest.mindforgeai.service.support.interview;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportItem;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportResponse;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.InterviewQuestionMapper;
import com.zest.mindforgeai.mapper.InterviewReportMapper;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import com.zest.mindforgeai.pojo.entity.InterviewReport;
import com.zest.mindforgeai.pojo.vo.InterviewReportVO;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.JobService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 面试报告：校验作答、调 AI 生成、落库并读取。 */
@Slf4j
@Component
public class InterviewReportCoordinator {

    private static final String FINISHED = "FINISHED";

    private final InterviewMapper interviewMapper;
    private final InterviewQuestionMapper questionMapper;
    private final InterviewReportMapper reportMapper;
    private final AiServiceClient aiServiceClient;
    private final AiQuotaService aiQuotaService;
    private final JobService jobService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final InterviewVoAssembler assembler;
    private final ObjectMapper objectMapper;

    public InterviewReportCoordinator(InterviewMapper interviewMapper,
                                      InterviewQuestionMapper questionMapper,
                                      InterviewReportMapper reportMapper,
                                      AiServiceClient aiServiceClient,
                                      AiQuotaService aiQuotaService,
                                      JobService jobService,
                                      AuditService auditService,
                                      TransactionTemplate transactionTemplate,
                                      InterviewVoAssembler assembler,
                                      ObjectMapper objectMapper) {
        this.interviewMapper = interviewMapper;
        this.questionMapper = questionMapper;
        this.reportMapper = reportMapper;
        this.aiServiceClient = aiServiceClient;
        this.aiQuotaService = aiQuotaService;
        this.jobService = jobService;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.assembler = assembler;
        this.objectMapper = objectMapper;
    }

    public InterviewReportVO finish(Interview interview) {
        Long interviewId = interview.getId();
        List<InterviewQuestion> questions = requireAnsweredQuestions(interviewId);
        List<InterviewReportItem> items = buildReportItems(questions);
        String jobTitle = resolveJobTitle(interviewId, interview.getJobId());

        aiQuotaService.consume(AiQuotaScene.INTERVIEW_REPORT, interview.getUserId());
        InterviewReportResponse data = aiServiceClient.buildReport(new InterviewReportRequest(
                String.valueOf(interview.getUserId()),
                String.valueOf(interviewId),
                interview.getInterviewType(),
                jobTitle,
                items));

        persistReport(interviewId, data);

        log.info("[method=finish] 面试报告 interviewId={} 综合={} 技术={} 沟通={} 问题解决={}",
                interviewId, data.overallScore(), data.technicalScore(),
                data.communicationScore(), data.problemSolvingScore());

        double overallScore = data.overallScore() == null ? 0 : data.overallScore();
        auditService.recordSuccess(AuditConstants.ACTION_INTERVIEW_FINISH,
                AuditConstants.RESOURCE_INTERVIEW, String.valueOf(interviewId),
                Map.of("questionCount", questions.size(),
                       "overallScore", overallScore));

        return getReport(interviewId);
    }

    public InterviewReportVO getReport(Long interviewId) {
        InterviewReport report = reportMapper.selectOne(new LambdaQueryWrapper<InterviewReport>()
                .eq(InterviewReport::getInterviewId, interviewId));
        // 还没结束（或结束但生成失败）时是「不存在」，不是「空报告」——
        // 返回一个字段全 null 的对象会让前端以为是「报告生成出来了但是空的」。
        if (report == null) {
            throw new BizException(ErrorCode.INTERVIEW_REPORT_NOT_FOUND);
        }
        return assembler.toReportVO(report);
    }

    private List<InterviewQuestion> requireAnsweredQuestions(Long interviewId) {
        List<InterviewQuestion> questions = questionMapper.selectList(
                new LambdaQueryWrapper<InterviewQuestion>()
                        .eq(InterviewQuestion::getInterviewId, interviewId)
                        .orderByAsc(InterviewQuestion::getQuestionNo));
        if (questions.isEmpty()) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "这场面试还没有题目");
        }
        if (questions.stream().noneMatch(q -> q.getAnsweredAt() != null)) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "还没有作答任何题目，无法生成报告");
        }
        return questions;
    }

    private List<InterviewReportItem> buildReportItems(List<InterviewQuestion> questions) {
        return questions.stream()
                .map(q -> new InterviewReportItem(
                        q.getQuestionNo(),
                        q.getQuestion(),
                        q.getUserAnswer(),
                        q.getScore() == null ? null : q.getScore().doubleValue(),
                        parseJsonNode(q.getAiAnalysis())))
                .toList();
    }

    private String resolveJobTitle(Long interviewId, Long jobId) {
        if (jobId == null) {
            return null;
        }
        try {
            return jobService.getDetail(jobId).getTitle();
        } catch (BizException e) {
            log.warn("[method=finish] 面试 {} 结束时关联职位 {} 已不可用（{}），软回退按通用岗位生成报告",
                    interviewId, jobId, e.getMessage());
            return null;
        }
    }

    /**
     * 落报告（一个事务）。
     * <p>
     * ⚠️ 先删后插：一场面试只有一份报告（表上有 {@code uk_report_interview}），
     * 重复调 finish 时是「重新生成并覆盖」，直接 insert 会撞唯一键。
     */
    private void persistReport(Long interviewId, InterviewReportResponse data) {
        transactionTemplate.executeWithoutResult(tx -> {
            reportMapper.delete(new LambdaQueryWrapper<InterviewReport>()
                    .eq(InterviewReport::getInterviewId, interviewId));

            reportMapper.insert(new InterviewReport()
                    .setInterviewId(interviewId)
                    .setOverallScore(toDecimal(data.overallScore()))
                    .setTechnicalScore(toDecimal(data.technicalScore()))
                    .setCommunicationScore(toDecimal(data.communicationScore()))
                    .setProblemSolvingScore(toDecimal(data.problemSolvingScore()))
                    .setEngineeringScore(toDecimal(data.engineeringScore()))
                    .setJobFitScore(toDecimal(data.jobFitScore()))
                    .setStrengthsJson(toJson(data.strengths()))
                    .setWeaknessesJson(toJson(data.weaknesses()))
                    .setSuggestionsJson(toJson(data.suggestions()))
                    .setReportText(data.reportText())
                    // 用的哪个模型由 Python 侧的配置决定，Java 这边看不到 ——
                    // 留 null 比瞎填一个强（填错了会让人以为报告是别的模型生成的）。
                    .setModelName(null));

            interviewMapper.update(null, new LambdaUpdateWrapper<Interview>()
                    .eq(Interview::getId, interviewId)
                    .set(Interview::getStatus, FINISHED)
                    .set(Interview::getFinishedAt, LocalDateTime.now())
                    .set(Interview::getUpdatedAt, LocalDateTime.now()));
        });
    }

    private JsonNode parseJsonNode(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.warn("JSON 解析失败，按空处理：{}", e.getMessage());
            return null;
        }
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("序列化失败，按空处理：{}", e.getMessage());
            return null;
        }
    }

    private BigDecimal toDecimal(Double value) {
        return value == null ? null : BigDecimal.valueOf(value);
    }
}