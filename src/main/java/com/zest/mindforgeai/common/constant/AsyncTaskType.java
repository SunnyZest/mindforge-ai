package com.zest.mindforgeai.common.constant;

import lombok.Getter;

import java.util.Arrays;

/**
 * 异步长任务类型枚举。
 *
 * @author crx
 * @since 2026-11-20
 */
@Getter
public enum AsyncTaskType {

    /** 简历 AI 优化建议（耗时约 90 秒） */
    RESUME_OPTIMIZE("RESUME_OPTIMIZE", 90, "简历AI优化建议"),

    /** 简历与职位匹配度分析（耗时约 60 秒） */
    JOB_MATCH("JOB_MATCH", 60, "简历与职位匹配度分析"),

    /** 面试考题生成（耗时约 45 秒） */
    INTERVIEW_GENERATE("INTERVIEW_GENERATE", 45, "面试考题生成"),

    /** 面试复盘评估报告生成（耗时约 120 秒） */
    INTERVIEW_REPORT("INTERVIEW_REPORT", 120, "面试复盘评估报告生成");

    private final String code;
    private final int estimatedSeconds;
    private final String description;

    AsyncTaskType(String code, int estimatedSeconds, String description) {
        this.code = code;
        this.estimatedSeconds = estimatedSeconds;
        this.description = description;
    }

    public static boolean isValid(String code) {
        if (code == null) {
            return false;
        }
        return Arrays.stream(values())
                .anyMatch(type -> type.getCode().equalsIgnoreCase(code.trim()));
    }

    public static AsyncTaskType fromCode(String code) {
        if (code == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(type -> type.getCode().equalsIgnoreCase(code.trim()))
                .findFirst()
                .orElse(null);
    }
}
