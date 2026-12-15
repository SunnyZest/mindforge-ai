package com.zest.mindforgeai.client.ai.dto.interview;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * 模拟面试的线上契约：出题、单题评分、复盘报告。
 * 字段名与 Python 侧 camelCase 对齐。
 */
public final class InterviewDtos {

    private InterviewDtos() {
    }

    public record InterviewGenerateRequest(String userId,
                                           String interviewId,
                                           String interviewType,
                                           String difficulty,
                                           Integer questionCount,
                                           String resumeText,
                                           String jobText,
                                           String knowledgeBaseId) {
        public InterviewGenerateRequest(String userId,
                                        String interviewId,
                                        String interviewType,
                                        String difficulty,
                                        Integer questionCount,
                                        String resumeText,
                                        String jobText) {
            this(userId, interviewId, interviewType, difficulty, questionCount, resumeText, jobText, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InterviewGenerateData(List<Question> questions) {

        /** questionNo 由 Python 重排为 1..N，可直接作为 interview_question.question_no。 */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Question(Integer questionNo,
                               String questionType,
                               String question,
                               List<String> expectedPoints,
                               String difficulty) {
        }
    }

    public record InterviewAnalyzeRequest(String userId,
                                          String interviewId,
                                          String question,
                                          String answer,
                                          List<String> expectedPoints,
                                          String interviewType) {
    }

    /** 三个分数均为 0~100。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InterviewAnalyzeData(Double score,
                                       Technical technical,
                                       Communication communication,
                                       List<String> missingPoints,
                                       String comment,
                                       String followUp) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Technical(Double score, List<String> strengths, List<String> weaknesses) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Communication(Double clarity, List<String> issues) {
        }
    }

    public record InterviewReportRequest(String userId,
                                         String interviewId,
                                         String interviewType,
                                         String jobTitle,
                                         List<ReportItem> items) {

        /** analysis 是 interview_question.ai_analysis 的原始 JSON。 */
        public record ReportItem(Integer questionNo,
                                 String question,
                                 String answer,
                                 Double score,
                                 JsonNode analysis) {
        }
    }

    /** 字段直接对齐 interview_report 表；engineering/jobFit 可只给其一。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InterviewReportData(Double overallScore,
                                      Double technicalScore,
                                      Double communicationScore,
                                      Double problemSolvingScore,
                                      Double engineeringScore,
                                      Double jobFitScore,
                                      List<String> strengths,
                                      List<String> weaknesses,
                                      List<String> suggestions,
                                      String reportText) {
    }
}