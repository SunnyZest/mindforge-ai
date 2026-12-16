package com.zest.mindforgeai.service.support.interview;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeResponse;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.query.SortSupport;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.InterviewQuestionMapper;
import com.zest.mindforgeai.pojo.dto.InterviewPracticeDTO;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import com.zest.mindforgeai.pojo.vo.InterviewMistakeStatsVO;
import com.zest.mindforgeai.pojo.vo.InterviewMistakeVO;
import com.zest.mindforgeai.pojo.vo.PageResultVO;
import com.zest.mindforgeai.security.util.SecurityUtils;
import com.zest.mindforgeai.service.AuditService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 面试错题本：汇总统计、筛选分页与单题重练。 */
@Slf4j
@Component
public class InterviewMistakeSupport {

    private static final long MAX_PAGE_SIZE = 100;
    private static final String FINISHED = "FINISHED";

    private static final Set<String> QUESTION_TYPES = Set.of("TECHNICAL", "BEHAVIORAL", "SITUATIONAL");
    private static final Set<String> DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");

    /** 错题本掌握分数线：低于 75 分视为待攻克薄弱项，>= 75 分视为已掌握 */
    private static final BigDecimal MASTERY_THRESHOLD = BigDecimal.valueOf(75.0);

    private final InterviewMapper interviewMapper;
    private final InterviewQuestionMapper questionMapper;
    private final InterviewAnswerAnalyzer answerAnalyzer;
    private final InterviewAnswerStore answerStore;
    private final InterviewVoAssembler assembler;
    private final AuditService auditService;

    public InterviewMistakeSupport(InterviewMapper interviewMapper,
                                   InterviewQuestionMapper questionMapper,
                                   InterviewAnswerAnalyzer answerAnalyzer,
                                   InterviewAnswerStore answerStore,
                                   InterviewVoAssembler assembler,
                                   AuditService auditService) {
        this.interviewMapper = interviewMapper;
        this.questionMapper = questionMapper;
        this.answerAnalyzer = answerAnalyzer;
        this.answerStore = answerStore;
        this.assembler = assembler;
        this.auditService = auditService;
    }

    public InterviewMistakeStatsVO getMistakeStats() {
        List<Interview> finished = interviewMapper.selectList(new LambdaQueryWrapper<Interview>()
                .select(Interview::getId)
                .eq(Interview::getUserId, SecurityUtils.getUserId())
                .eq(Interview::getStatus, FINISHED));

        InterviewMistakeStatsVO vo = new InterviewMistakeStatsVO();
        if (finished.isEmpty()) {
            vo.setTotalAnswered(0L);
            vo.setWeakCount(0L);
            vo.setMasteredCount(0L);
            vo.setAverageScore(null);
            return vo;
        }

        List<Long> interviewIds = finished.stream().map(Interview::getId).toList();
        List<InterviewQuestion> answered = questionMapper.selectList(
                new LambdaQueryWrapper<InterviewQuestion>()
                        .select(InterviewQuestion::getId, InterviewQuestion::getScore)
                        .in(InterviewQuestion::getInterviewId, interviewIds)
                        .isNotNull(InterviewQuestion::getAnsweredAt));

        aggregateMistakeScores(answered, vo);
        return vo;
    }

    private void aggregateMistakeScores(List<InterviewQuestion> answered, InterviewMistakeStatsVO vo) {
        long total = answered.size();
        long weak = 0L;
        long mastered = 0L;
        BigDecimal sum = BigDecimal.ZERO;

        for (InterviewQuestion question : answered) {
            if (question == null) {
                continue;
            }
            BigDecimal score = question.getScore() == null ? BigDecimal.ZERO : question.getScore();
            sum = sum.add(score);
            if (score.compareTo(MASTERY_THRESHOLD) < 0) {
                weak++;
            } else {
                mastered++;
            }
        }

        vo.setTotalAnswered(total);
        vo.setWeakCount(weak);
        vo.setMasteredCount(mastered);
        vo.setAverageScore(total == 0 ? null
                : sum.divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP).doubleValue());
    }

    public PageResultVO<InterviewMistakeVO> pageMistakes(long page, long pageSize,
                                                         String masteryStatus,
                                                         String questionType,
                                                         String difficulty,
                                                         String keyword) {
        long safePage = Math.max(1, page);
        long safeSize = Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);

        List<Interview> finished = interviewMapper.selectList(new LambdaQueryWrapper<Interview>()
                .select(Interview::getId, Interview::getTitle, Interview::getInterviewType)
                .eq(Interview::getUserId, SecurityUtils.getUserId())
                .eq(Interview::getStatus, FINISHED));

        if (finished.isEmpty()) {
            return PageResultVO.of(new Page<>(safePage, safeSize, 0), List.of());
        }

        Map<Long, Interview> interviewMap = finished.stream()
                .collect(Collectors.toMap(Interview::getId, Function.identity(), (a, b) -> a));

        String mode = StringUtils.hasText(masteryStatus) ? masteryStatus.trim().toUpperCase() : "WEAK";
        String safeKeyword = SortSupport.escapeLike(keyword);
        String qType = StringUtils.hasText(questionType) ? questionType.trim().toUpperCase() : null;
        if (qType != null && !QUESTION_TYPES.contains(qType)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的题型：" + questionType);
        }
        String diff = StringUtils.hasText(difficulty) ? difficulty.trim().toUpperCase() : null;
        if (diff != null && !DIFFICULTIES.contains(diff)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的难度：" + difficulty);
        }

        LambdaQueryWrapper<InterviewQuestion> wrapper = new LambdaQueryWrapper<InterviewQuestion>()
                .in(InterviewQuestion::getInterviewId, interviewMap.keySet())
                .isNotNull(InterviewQuestion::getAnsweredAt)
                .lt("WEAK".equals(mode), InterviewQuestion::getScore, MASTERY_THRESHOLD)
                .ge("MASTERED".equals(mode), InterviewQuestion::getScore, MASTERY_THRESHOLD)
                .eq(qType != null, InterviewQuestion::getQuestionType, qType)
                .eq(diff != null, InterviewQuestion::getDifficulty, diff)
                .like(StringUtils.hasText(safeKeyword), InterviewQuestion::getQuestion, safeKeyword)
                .orderByAsc(InterviewQuestion::getScore)
                .orderByDesc(InterviewQuestion::getAnsweredAt)
                .orderByDesc(InterviewQuestion::getId);

        Page<InterviewQuestion> result = questionMapper.selectPage(new Page<>(safePage, safeSize), wrapper);
        List<InterviewMistakeVO> records = result.getRecords().stream()
                .map(q -> toMistakeVO(q, interviewMap.get(q.getInterviewId())))
                .toList();

        return PageResultVO.of(result, records);
    }

    public InterviewMistakeVO practiceQuestion(Long questionId, InterviewPracticeDTO dto) {
        InterviewQuestion question = questionMapper.selectById(questionId);
        if (question == null) {
            throw new BizException(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND);
        }

        Interview interview = requireOwned(question.getInterviewId());
        if (!FINISHED.equals(interview.getStatus())) {
            throw new BizException(ErrorCode.STATUS_CONFLICT, "该场面试尚未结束，请先在面试流程中完成作答");
        }

        String answer = dto == null || dto.getAnswer() == null ? "" : dto.getAnswer().trim();
        if (!StringUtils.hasText(answer)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "重练回答内容不能为空");
        }

        InterviewAnalyzeResponse data = answerAnalyzer.analyze(interview, question, answer);
        answerStore.save(question.getId(), answer, data);

        log.info("错题本重练 questionId={} interviewId={} 原得分={} 新得分={}",
                questionId, interview.getId(), question.getScore(), data.score());

        double score = data.score() == null ? 0 : data.score();
        auditService.recordSuccess(AuditConstants.ACTION_INTERVIEW_ANSWER,
                AuditConstants.RESOURCE_INTERVIEW, String.valueOf(interview.getId()),
                Map.of("questionId", String.valueOf(questionId),
                       "questionNo", question.getQuestionNo(),
                       "practice", true,
                       "score", score));

        InterviewQuestion updated = questionMapper.selectById(questionId);
        return toMistakeVO(updated, interview);
    }

    private Interview requireOwned(Long id) {
        Interview interview = interviewMapper.selectById(id);
        if (interview == null || !interview.getUserId().equals(SecurityUtils.getUserId())) {
            throw new BizException(ErrorCode.INTERVIEW_NOT_FOUND);
        }
        return interview;
    }

    private InterviewMistakeVO toMistakeVO(InterviewQuestion question, Interview interview) {
        InterviewMistakeVO vo = new InterviewMistakeVO();
        vo.setQuestionId(String.valueOf(question.getId()));
        vo.setInterviewId(String.valueOf(question.getInterviewId()));
        vo.setInterviewTitle(interview == null ? "历史模拟面试" : interview.getTitle());
        vo.setInterviewType(interview == null ? "TECHNICAL" : interview.getInterviewType());
        vo.setQuestionNo(question.getQuestionNo());
        vo.setQuestionType(question.getQuestionType());
        vo.setDifficulty(question.getDifficulty());
        vo.setQuestion(question.getQuestion());
        vo.setUserAnswer(question.getUserAnswer());
        Double score = question.getScore() == null ? null : question.getScore().doubleValue();
        vo.setScore(score);
        vo.setMastered(question.getScore() != null && question.getScore().compareTo(MASTERY_THRESHOLD) >= 0);
        vo.setAiAnalysis(assembler.toAnalysisVO(question.getAiAnalysis()));
        vo.setExpectedPoints(assembler.parseStringList(question.getExpectedPoints()));
        vo.setAnsweredAt(question.getAnsweredAt());
        return vo;
    }
}