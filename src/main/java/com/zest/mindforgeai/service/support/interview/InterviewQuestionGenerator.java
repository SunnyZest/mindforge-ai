package com.zest.mindforgeai.service.support.interview;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGenerateRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGenerateResponse;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGeneratedQuestion;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.InterviewQuestionMapper;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import com.zest.mindforgeai.pojo.vo.JobDetailVO;
import com.zest.mindforgeai.pojo.vo.ResumeDetailVO;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.JobService;
import com.zest.mindforgeai.service.KnowledgeBaseService;
import com.zest.mindforgeai.service.ResumeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 面试出题：校验状态、拼上下文、调 AI、落库。 */
@Slf4j
@Component
public class InterviewQuestionGenerator {

    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final String FINISHED = "FINISHED";

    private static final int DEFAULT_QUESTION_COUNT = 5;
    /** 上限对齐 Python 侧 InterviewGenerateRequest.questionCount 的 le=20 */
    private static final int MAX_QUESTION_COUNT = 20;

    private final InterviewMapper interviewMapper;
    private final InterviewQuestionMapper questionMapper;
    private final AiServiceClient aiServiceClient;
    private final AiQuotaService aiQuotaService;
    private final ResumeService resumeService;
    private final JobService jobService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public InterviewQuestionGenerator(InterviewMapper interviewMapper,
                                      InterviewQuestionMapper questionMapper,
                                      AiServiceClient aiServiceClient,
                                      AiQuotaService aiQuotaService,
                                      ResumeService resumeService,
                                      JobService jobService,
                                      KnowledgeBaseService knowledgeBaseService,
                                      AuditService auditService,
                                      TransactionTemplate transactionTemplate,
                                      ObjectMapper objectMapper) {
        this.interviewMapper = interviewMapper;
        this.questionMapper = questionMapper;
        this.aiServiceClient = aiServiceClient;
        this.aiQuotaService = aiQuotaService;
        this.resumeService = resumeService;
        this.jobService = jobService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    public void generate(Interview interview) {
        validateState(interview);

        Long interviewId = interview.getId();
        String resumeText = resolveResumeText(interviewId, interview.getResumeId());
        JobContext jobContext = resolveJobContext(interviewId, interview.getJobId(),
                interview.getTitle(), resumeText);

        List<InterviewGeneratedQuestion> questions =
                invokeAi(interview, resumeText, jobContext.text());
        int saved = persistQuestions(interviewId, questions);

        log.info("[method=generate] 面试出题 interviewId={} 实际 {} 道（计划 {} 道）岗位={}",
                interviewId, saved, interview.getQuestionCount(), jobContext.title());
        auditService.recordSuccess(AuditConstants.ACTION_INTERVIEW_GENERATE,
                AuditConstants.RESOURCE_INTERVIEW, String.valueOf(interviewId),
                Map.of("questionCount", saved));
    }

    private void validateState(Interview interview) {
        if (FINISHED.equals(interview.getStatus())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "面试已结束，不能再重新出题");
        }
        if (IN_PROGRESS.equals(interview.getStatus())) {
            // 已经答了一半再换一套题，用户答过的就全对不上了
            throw new BizException(ErrorCode.STATUS_CONFLICT, "面试已开始作答，不能再重新出题");
        }
    }

    private String resolveResumeText(Long interviewId, Long resumeId) {
        if (resumeId == null) {
            return null;
        }
        try {
            ResumeDetailVO resume = resumeService.getDetail(resumeId);
            String resumeText = resume.getRawContent();
            // 简历没解析就没内容可问 —— 让用户先去解析，
            // 而不是拿一份空简历让模型瞎出题（出来的题会完全跑偏）。
            if (!StringUtils.hasText(resumeText)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "关联的简历还没有解析过，请先解析再出题");
            }
            return resumeText;
        } catch (BizException e) {
            if (e.getCode() == ErrorCode.RESUME_NOT_FOUND.getCode()) {
                log.warn("[method=generate] 面试 {} 关联的简历 {} 已删除，软回退为按岗位/通用题库出题",
                        interviewId, resumeId);
                return null;
            }
            throw e;
        }
    }

    private record JobContext(String text, String title) {}

    private JobContext resolveJobContext(Long interviewId, Long jobId,
                                         String interviewTitle, String resumeText) {
        String jobText = null;
        String jobTitle = null;
        if (jobId != null) {
            try {
                JobDetailVO job = jobService.getDetail(jobId);
                jobText = job.getRawContent();
                jobTitle = job.getTitle();
                // JD 没解析只是少一点针对性，不拦 —— 出题主要靠简历。
            } catch (BizException e) {
                if (e.getCode() == ErrorCode.JOB_NOT_FOUND.getCode()) {
                    log.warn("[method=generate] 面试 {} 关联的职位 {} 已删除，软回退为不针对具体岗位出题",
                            interviewId, jobId);
                } else {
                    throw e;
                }
            }
        }
        if (!StringUtils.hasText(resumeText) && !StringUtils.hasText(jobText)) {
            jobText = StringUtils.hasText(interviewTitle) ? interviewTitle : "通用技术岗位";
        }
        return new JobContext(jobText, jobTitle);
    }

    private List<InterviewGeneratedQuestion> invokeAi(Interview interview,
                                                      String resumeText,
                                                      String jobText) {
        String systemKbIds = knowledgeBaseService.resolveDualTrackKbIds(null);
        aiQuotaService.consume(AiQuotaScene.INTERVIEW_GENERATE, interview.getUserId());
        InterviewGenerateResponse data = aiServiceClient.generateQuestions(new InterviewGenerateRequest(
                String.valueOf(interview.getUserId()),
                String.valueOf(interview.getId()),
                interview.getInterviewType(),
                interview.getDifficulty(),
                clampQuestionCount(interview.getQuestionCount()),
                resumeText,
                jobText,
                systemKbIds));

        List<InterviewGeneratedQuestion> questions =
                data.questions() == null ? List.of() : data.questions();

        // Python 侧正常不会返回空（它自己会兜底），真返回了说明模型抽风。
        // 不报错的话会留下一个「0 道题但状态正常」的面试 —— 用户点开始就卡在那里，
        // 而且看不出是出题失败了。
        if (questions.isEmpty()) {
            throw new BizException(ErrorCode.AI_SERVICE_ERROR, "AI 没有生成任何题目，请重试");
        }
        return questions;
    }

    private int clampQuestionCount(Integer value) {
        if (value == null) {
            return DEFAULT_QUESTION_COUNT;
        }
        return Math.min(Math.max(value, 1), MAX_QUESTION_COUNT);
    }

    /**
     * 落题（一个事务）。
     * <p>
     * ★ <b>先清后出</b>：让「重试出题」和「换一套题」都走同一条路，
     * 不用判断「是不是第一次出」。同时也避免了并发重复出题撞
     * {@code uk_interview_question_no} 唯一键。
     * <p>
     * ⚠️ {@code question_no} 这里<b>自己重排</b>成 1..N，不信模型给的编号 ——
     * 模型经常从 0 开始、跳号，或者几道题共用一个号，
     * 而唯一键和「下一题」的逻辑都依赖它连续。
     *
     * @return 实际落库的题数（题干为空的条目会被丢掉）
     */
    private int persistQuestions(Long interviewId, List<InterviewGeneratedQuestion> questions) {
        int[] saved = new int[1];

        transactionTemplate.executeWithoutResult(tx -> {
            questionMapper.delete(new LambdaQueryWrapper<InterviewQuestion>()
                    .eq(InterviewQuestion::getInterviewId, interviewId));

            for (InterviewGeneratedQuestion src : questions) {
                if (!StringUtils.hasText(src.question())) {
                    continue;       // 没有题干的条目直接丢
                }
                saved[0]++;
                questionMapper.insert(new InterviewQuestion()
                        .setInterviewId(interviewId)
                        .setQuestionNo(saved[0])
                        .setQuestionType(src.questionType())
                        .setQuestion(src.question())
                        .setExpectedPoints(toJson(src.expectedPoints()))
                        .setDifficulty(src.difficulty()));
            }

            // 按实际题数回写：用户选的 5 道，模型可能只出了 4 道，
            // 这时候 question_count 必须是 4，否则前端按 5 道去算进度会永远差一题。
            interviewMapper.update(null, new LambdaUpdateWrapper<Interview>()
                    .eq(Interview::getId, interviewId)
                    .set(Interview::getQuestionCount, saved[0])
                    .set(Interview::getUpdatedAt, LocalDateTime.now()));
        });

        return saved[0];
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
}