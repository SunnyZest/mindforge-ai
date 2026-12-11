package com.zest.mindforgeai.service;

import com.zest.mindforgeai.pojo.vo.AiGuardStatusVO;

/**
 * AI 成本与滥用防护闸门。
 * <p>
 * 解决「单点配额挡不住」的问题：分钟级限速、单用户/全站 token 预算、
 * 全站调用预算、紧急开关、并发槽位、注册/验证码 IP 日限、新账号冷却。
 *
 * @author crx
 * @since 2026-12-10
 */
public interface AbuseGuardService {

    /**
     * 每次真正发起 AI 调用前执行。
     *
     * @param scene  AI 配额场景，如 CHAT / RESUME_PARSE
     * @param userId 触发用户；系统调用可为空
     */
    void assertAiAllowed(String scene, Long userId);

    /** Python 上报 token 用量后累计到用户/全站预算。 */
    void recordTokens(Long userId, String scene, long totalTokens);

    /** 获取一个流式对话并发槽位。 */
    boolean tryAcquireStreamSlot(Long userId);

    /** 释放流式对话并发槽位；重复释放会兜底归零。 */
    void releaseStreamSlot(Long userId);

    /** 同一 IP 每日注册次数上限。 */
    void checkRegistrationIp(String ip);

    /** 同一 IP 每日发送验证码次数上限。 */
    void checkVerificationIp(String ip);

    /** 邮箱域名黑名单（精确域名或后缀）。 */
    void assertEmailDomainAllowed(String email);

    /** 紧急停用开关是否打开（配置静态开关 + Redis 动态键）。 */
    boolean isKillSwitchOn();

    /** 打开/关闭紧急停用开关。 */
    void setKillSwitch(boolean enabled, String reason);

    /** 当前预算与开关状态。 */
    AiGuardStatusVO status();

    /** 预算阈值告警去重：同一天同一档位只返回一次 true。 */
    boolean markBudgetAlertOnce(String level);

    /** 后台流水线（Python poller 认领文档）是否应暂停。 */
    boolean shouldPauseBackgroundAi();

    /** 单用户同时进行中的异步长任务上限。 */
    int getAsyncMaxPerUser();

    /** 首页 AI 状态缓存秒数。 */
    int getAppStatusCacheSeconds();
}