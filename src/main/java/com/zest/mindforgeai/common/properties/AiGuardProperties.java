package com.zest.mindforgeai.common.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 成本与滥用防护配置，对应 {@code mindforge.ai.guard.*}。
 * <p>
 * 这一层是 {@code mindforge.ai.quota} 的补充：quota 只管「每天多少次」，
 * 这里管「每分钟多快、单用户/全站每天多少 token、能不能一键停」。
 * 两者叠加，才能同时挡住「一个账号狂刷」和「一批账号慢慢刷」。
 *
 * @author crx
 * @since 2026-12-10
 */
@Data
@Component
@ConfigurationProperties(prefix = "mindforge.ai.guard")
public class AiGuardProperties {

    /** 总开关。false 时只保留 kill-switch 生效，其余限额全部跳过（本地开发用） */
    private boolean enabled = true;

    /** 静态紧急开关。线上更推荐用管理端动态开关（Redis 键），这里留作配置级兜底 */
    private boolean killSwitch = false;

    /** 全站每日 token 预算；<= 0 表示不限 */
    private long globalDailyTokenBudget = 5_000_000L;

    /** 单用户每日 token 预算；<= 0 表示不限 */
    private long perUserDailyTokenBudget = 500_000L;

    /** 全站每日 AI 调用次数预算；<= 0 表示不限 */
    private long globalDailyCallBudget = 20_000L;

    /** 单用户同时进行中的流式对话数上限；<= 0 表示不限 */
    private int streamMaxPerUser = 2;

    /** 单用户同时进行中的异步长任务数上限；<= 0 表示不限 */
    private int asyncMaxPerUser = 2;

    /** 新账号注册后多少分钟内禁止调用 AI；0 表示不限制 */
    private int newAccountCooldownMinutes = 30;

    /** 同一 IP 每日最多注册次数；<= 0 表示不限 */
    private int registrationDailyPerIp = 20;

    /** 同一 IP 每日最多发送验证码次数；<= 0 表示不限 */
    private int verificationDailyPerIp = 50;

    /** 首页 AI 状态探测缓存秒数；<= 0 表示不缓存 */
    private int appStatusCacheSeconds = 10;

    /** 未在 perMinuteLimits 中配置的场景使用的每分钟上限 */
    private int defaultPerMinuteLimit = 10;

    /**
     * 场景 → 每用户每分钟调用上限。
     * <p>
     * 默认值按成本粗略排序：聊天/答题稍高，解析/报告更低。
     * 配置里写了同名 key 会覆盖默认值。
     */
    private Map<String, Integer> perMinuteLimits = defaultPerMinuteLimits();

    /** 禁止注册的邮箱域名（支持精确域名或后缀，如 disposable.example） */
    private List<String> blockedEmailDomains = new ArrayList<>();

    private static Map<String, Integer> defaultPerMinuteLimits() {
        Map<String, Integer> limits = new LinkedHashMap<>();
        limits.put("CHAT", 6);
        limits.put("RAG_SEARCH", 20);
        limits.put("RESUME_PARSE", 2);
        limits.put("RESUME_OPTIMIZE", 2);
        limits.put("JOB_PARSE", 4);
        limits.put("RESUME_MATCH", 2);
        limits.put("INTERVIEW_GENERATE", 2);
        limits.put("INTERVIEW_ANSWER", 10);
        limits.put("INTERVIEW_REPORT", 2);
        limits.put("SALARY_ESTIMATE", 2);
        limits.put("INVITATION_EXTRACT", 6);
        return limits;
    }
}