package com.zest.mindforgeai.common.constant;

import java.util.List;

/**
 * 需要计入 AI 配额的业务场景。
 * <p>
 * 只收「真的会调模型」的场景。本地计算、缓存命中、纯检索不计入 ——
 * 否则用户会被自己没花钱的操作扣掉额度。
 *
 * @author crx
 * @since 2026-12-05
 */
public final class AiQuotaScene {

    private AiQuotaScene() {
    }

    public static final String CHAT = "CHAT";
    public static final String RESUME_PARSE = "RESUME_PARSE";
    public static final String RESUME_OPTIMIZE = "RESUME_OPTIMIZE";
    public static final String JOB_PARSE = "JOB_PARSE";
    public static final String RESUME_MATCH = "RESUME_MATCH";
    public static final String INTERVIEW_GENERATE = "INTERVIEW_GENERATE";
    public static final String INTERVIEW_ANSWER = "INTERVIEW_ANSWER";
    public static final String INTERVIEW_REPORT = "INTERVIEW_REPORT";
    public static final String SALARY_ESTIMATE = "SALARY_ESTIMATE";

    /** 全部场景，顺序即前端展示顺序（按用户使用频率从高到低） */
    public static final List<String> ALL = List.of(
            CHAT,
            RESUME_PARSE,
            RESUME_OPTIMIZE,
            JOB_PARSE,
            RESUME_MATCH,
            INTERVIEW_GENERATE,
            INTERVIEW_ANSWER,
            INTERVIEW_REPORT,
            SALARY_ESTIMATE);
}
