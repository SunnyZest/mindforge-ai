package com.zest.mindforgeai.service.support.interview;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeResponse;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import com.zest.mindforgeai.pojo.entity.InterviewReport;
import com.zest.mindforgeai.pojo.vo.InterviewAnalysisVO;
import com.zest.mindforgeai.pojo.vo.InterviewAnswerResultVO;
import com.zest.mindforgeai.pojo.vo.InterviewDetailVO;
import com.zest.mindforgeai.pojo.vo.InterviewQuestionVO;
import com.zest.mindforgeai.pojo.vo.InterviewReportVO;
import com.zest.mindforgeai.pojo.vo.InterviewVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 面试实体 → 前端 VO 的纯转换。 */
@Slf4j
@Component
public class InterviewVoAssembler {

    private final ObjectMapper objectMapper;

    public InterviewVoAssembler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public InterviewVO toVO(Interview interview, Map<Long, InterviewProgress> progress) {
        InterviewProgress p = progress.get(interview.getId());
        return toVO(interview,
                p == null ? 0 : p.total(),
                p == null ? 0 : p.answered(),
                p == null ? null : p.average());
    }

    public InterviewVO toVO(Interview interview, int questionCount, int answered, Double averageScore) {
        InterviewVO vo = new InterviewVO();
        vo.setId(String.valueOf(interview.getId()));
        vo.setTitle(interview.getTitle());
        vo.setInterviewType(interview.getInterviewType());
        vo.setDifficulty(interview.getDifficulty());
        vo.setStatus(interview.getStatus());
        vo.setQuestionCount(questionCount);
        vo.setAnsweredCount(answered);
        vo.setAverageScore(averageScore);
        vo.setResumeId(interview.getResumeId() == null ? null : String.valueOf(interview.getResumeId()));
        vo.setJobId(interview.getJobId() == null ? null : String.valueOf(interview.getJobId()));
        vo.setStartedAt(interview.getStartedAt());
        vo.setFinishedAt(interview.getFinishedAt());
        vo.setCreatedAt(interview.getCreatedAt());
        return vo;
    }

    public InterviewDetailVO toDetailVO(Interview interview, List<InterviewQuestion> questions) {
        boolean revealExpectedPoints = "FINISHED".equals(interview.getStatus());
        List<InterviewQuestionVO> items = questions.stream()
                .map(q -> toQuestionVO(q, revealExpectedPoints))
                .toList();

        InterviewDetailVO vo = new InterviewDetailVO();
        vo.setId(String.valueOf(interview.getId()));
        vo.setTitle(interview.getTitle());
        vo.setInterviewType(interview.getInterviewType());
        vo.setDifficulty(interview.getDifficulty());
        vo.setStatus(interview.getStatus());
        vo.setQuestionCount(items.size());
        vo.setAnsweredCount((int) questions.stream()
                .filter(q -> q.getAnsweredAt() != null).count());
        vo.setResumeId(interview.getResumeId() == null ? null : String.valueOf(interview.getResumeId()));
        vo.setJobId(interview.getJobId() == null ? null : String.valueOf(interview.getJobId()));
        vo.setStartedAt(interview.getStartedAt());
        vo.setFinishedAt(interview.getFinishedAt());
        vo.setCreatedAt(interview.getCreatedAt());
        vo.setQuestions(items);
        return vo;
    }

    public InterviewAnswerResultVO.NextQuestionVO toNextQuestionVO(InterviewQuestion question) {
        InterviewAnswerResultVO.NextQuestionVO vo = new InterviewAnswerResultVO.NextQuestionVO();
        vo.setId(String.valueOf(question.getId()));
        vo.setQuestionNo(question.getQuestionNo());
        vo.setQuestion(question.getQuestion());
        vo.setQuestionType(question.getQuestionType());
        vo.setDifficulty(question.getDifficulty());
        return vo;
    }

    public InterviewAnalysisVO toAnalysisVO(InterviewAnalyzeResponse data) {
        InterviewAnalysisVO vo = new InterviewAnalysisVO();
        vo.setScore(data.score());

        if (data.technical() != null) {
            InterviewAnalysisVO.Technical t = new InterviewAnalysisVO.Technical();
            t.setScore(data.technical().score());
            t.setStrengths(nullToEmpty(data.technical().strengths()));
            t.setWeaknesses(nullToEmpty(data.technical().weaknesses()));
            vo.setTechnical(t);
        }
        if (data.communication() != null) {
            InterviewAnalysisVO.Communication c = new InterviewAnalysisVO.Communication();
            c.setClarity(data.communication().clarity());
            c.setIssues(nullToEmpty(data.communication().issues()));
            vo.setCommunication(c);
        }

        vo.setMissingPoints(nullToEmpty(data.missingPoints()));
        vo.setComment(data.comment());
        vo.setFollowUp(data.followUp());
        return vo;
    }

    /** 库里存的分析 JSON → VO；内容损坏时返回 null。 */
    public InterviewAnalysisVO toAnalysisVO(String analysisJson) {
        if (!StringUtils.hasText(analysisJson)) {
            return null;
        }
        try {
            return objectMapper.readValue(analysisJson, InterviewAnalysisVO.class);
        } catch (Exception e) {
            log.warn("面试题的分析数据不是合法 JSON，按无分析处理：{}", e.getMessage());
            return null;
        }
    }

    public InterviewReportVO toReportVO(InterviewReport report) {
        InterviewReportVO vo = new InterviewReportVO();
        vo.setId(String.valueOf(report.getId()));
        vo.setInterviewId(String.valueOf(report.getInterviewId()));
        vo.setOverallScore(toDouble(report.getOverallScore()));
        vo.setTechnicalScore(toDouble(report.getTechnicalScore()));
        vo.setCommunicationScore(toDouble(report.getCommunicationScore()));
        vo.setProblemSolvingScore(toDouble(report.getProblemSolvingScore()));
        vo.setEngineeringScore(toDouble(report.getEngineeringScore()));
        vo.setJobFitScore(toDouble(report.getJobFitScore()));
        vo.setStrengths(parseStringList(report.getStrengthsJson()));
        vo.setWeaknesses(parseStringList(report.getWeaknessesJson()));
        vo.setSuggestions(parseStringList(report.getSuggestionsJson()));
        vo.setReportText(report.getReportText());
        vo.setCreatedAt(report.getCreatedAt());
        return vo;
    }

    public String defaultTitle(String jobTitle, String resumeName) {
        if (StringUtils.hasText(jobTitle)) {
            return jobTitle + " · 模拟面试";
        }
        if (StringUtils.hasText(resumeName)) {
            return resumeName + " · 模拟面试";
        }
        return "模拟面试";
    }

    /** JSON 数组字符串 → List；解析失败返回空列表。 */
    public List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> list = objectMapper.readValue(json, new TypeReference<>() {
            });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.warn("JSON 数组解析失败，按空处理：{}", e.getMessage());
            return List.of();
        }
    }

    private InterviewQuestionVO toQuestionVO(InterviewQuestion question, boolean revealExpectedPoints) {
        InterviewQuestionVO vo = new InterviewQuestionVO();
        vo.setId(String.valueOf(question.getId()));
        vo.setQuestionNo(question.getQuestionNo());
        vo.setQuestionType(question.getQuestionType());
        vo.setQuestion(question.getQuestion());
        vo.setDifficulty(question.getDifficulty());
        vo.setAnswered(question.getAnsweredAt() != null);
        vo.setUserAnswer(question.getUserAnswer());
        vo.setScore(question.getScore() == null ? null : question.getScore().doubleValue());
        vo.setAiAnalysis(toAnalysisVO(question.getAiAnalysis()));
        vo.setAnsweredAt(question.getAnsweredAt());
        vo.setExpectedPoints(revealExpectedPoints
                ? parseStringList(question.getExpectedPoints())
                : null);
        return vo;
    }

    private Double toDouble(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}