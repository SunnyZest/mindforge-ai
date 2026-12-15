package com.zest.mindforgeai.client.ai.dto.resume;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * 简历解析 / 优化 / 匹配的线上契约。
 * 字段名与 Python 侧 camelCase 对齐，不直接暴露给前端。
 */
public final class ResumeDtos {

    private ResumeDtos() {
    }

    public record ResumeParseRequest(String userId,
                                     String resumeId,
                                     String fileUrl,
                                     String fileType,
                                     String targetPosition) {
    }

    /**
     * structured 是嵌套 JSON，可原样写入 JSON 列；
     * rawText / pageCount 由 Python 提取后回传，Java 侧取不到。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResumeParseData(String rawText,
                                  Integer pageCount,
                                  String summary,
                                  JsonNode structured,
                                  List<Skill> skills,
                                  Boolean truncated) {

        /** 与数据库实体 ResumeSkill 区分，故只叫 Skill。 */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Skill(String name, String type, String proficiency, Double years) {
        }
    }

    public record ResumeAnalyzeRequest(String userId,
                                       String resumeId,
                                       String resumeText,
                                       String jobText,
                                       String target,
                                       String knowledgeBaseId) {
        public ResumeAnalyzeRequest(String userId,
                                    String resumeId,
                                    String resumeText,
                                    String jobText,
                                    String target) {
            this(userId, resumeId, resumeText, jobText, target, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResumeAnalyzeData(Double overallScore,
                                    String summary,
                                    List<String> highlights,
                                    List<AnalyzeItem> items,
                                    Boolean truncated) {

        /**
         * needsFact=true 时 rewritten 必为 null，由 missingFact 说明要用户补什么；
         * false 时 rewritten 只是表达改写，事实不变。
         */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record AnalyzeItem(String target,
                                  String original,
                                  String issue,
                                  String suggestion,
                                  String rewritten,
                                  Boolean needsFact,
                                  String missingFact) {
        }
    }

    /** 传简历 + JD 两段文本，Python 不连数据库。 */
    public record ResumeMatchRequest(String userId,
                                     String resumeId,
                                     String jobId,
                                     String resumeText,
                                     String jobText) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResumeMatchData(Double overallScore,
                                  String summary,
                                  List<MatchItem> items,
                                  List<String> matchedSkills,
                                  List<String> missingSkills,
                                  List<String> matchedExperience,
                                  List<String> missingExperience,
                                  List<String> suggestions,
                                  Boolean truncated) {

        /** verdict=MATCHED 时 evidence 必非空；其余结论允许为空。 */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record MatchItem(String category,
                                String requirement,
                                String verdict,
                                String evidence,
                                String advice) {
        }
    }
}