package com.zest.mindforgeai.task;

import com.zest.mindforgeai.common.lock.DistributedLockTemplate;
import com.zest.mindforgeai.common.properties.AiGuardProperties;
import com.zest.mindforgeai.pojo.vo.AiGuardStatusVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import com.zest.mindforgeai.service.AlertService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * AI 预算阈值巡检。
 * <p>
 * 光有「超限后拒绝」不够 —— 发现时往往已经花掉一大笔。这个任务在预算用到
 * 70% / 90% / 100% 时各告警一次（按天去重），让运维在彻底打满之前介入。
 *
 * @author crx
 * @since 2026-12-10
 */
@Slf4j
@Component
public class AiBudgetMonitorTask {

    private static final String LOCK_KEY = "mf:lock:task:ai-budget-monitor";

    private final AbuseGuardService abuseGuardService;
    private final AiGuardProperties properties;
    private final AlertService alertService;
    private final DistributedLockTemplate lockTemplate;

    public AiBudgetMonitorTask(AbuseGuardService abuseGuardService,
                               AiGuardProperties properties,
                               AlertService alertService,
                               DistributedLockTemplate lockTemplate) {
        this.abuseGuardService = abuseGuardService;
        this.properties = properties;
        this.alertService = alertService;
        this.lockTemplate = lockTemplate;
    }

    @Scheduled(fixedDelay = 600_000L, initialDelay = 60_000L)
    public void monitor() {
        if (!properties.isEnabled()) {
            return;
        }
        // 多实例下只让一个节点告警；Redis 故障时锁模板会降级本地执行，仍能告警。
        lockTemplate.executeWithLock(LOCK_KEY, Duration.ofMinutes(5), this::check);
    }

    private void check() {
        AiGuardStatusVO status = abuseGuardService.status();
        checkTokenLevel(status, 0.70, "70");
        checkTokenLevel(status, 0.90, "90");
        checkTokenLevel(status, 1.00, "100");
        checkCallLevel(status, 0.90, "90");
        checkCallLevel(status, 1.00, "100");
    }

    private void checkTokenLevel(AiGuardStatusVO status, double ratio, String level) {
        long budget = status.getGlobalTokenBudget() == null ? 0 : status.getGlobalTokenBudget();
        long used = status.getGlobalTokensUsed() == null ? 0 : status.getGlobalTokensUsed();
        if (budget <= 0 || used < budget * ratio) {
            return;
        }
        if (!abuseGuardService.markBudgetAlertOnce("TOKEN_" + level)) {
            return;
        }
        String detail = String.format("{\"type\":\"tokens\",\"used\":%d,\"budget\":%d,\"level\":\"%s\"}",
                used, budget, level);
        alertService.createFromAudit(null, "AI_BUDGET_THRESHOLD_" + level,
                "AI_GUARD", "global", null, false, detail);
        log.warn("[AiBudgetMonitor] 全局 AI token 预算达到 {}%：used={} budget={}", level, used, budget);
    }

    private void checkCallLevel(AiGuardStatusVO status, double ratio, String level) {
        long budget = status.getGlobalCallBudget() == null ? 0 : status.getGlobalCallBudget();
        long used = status.getGlobalCallsUsed() == null ? 0 : status.getGlobalCallsUsed();
        if (budget <= 0 || used < budget * ratio) {
            return;
        }
        if (!abuseGuardService.markBudgetAlertOnce("CALL_" + level)) {
            return;
        }
        String detail = String.format("{\"type\":\"calls\",\"used\":%d,\"budget\":%d,\"level\":\"%s\"}",
                used, budget, level);
        alertService.createFromAudit(null, "AI_CALL_BUDGET_THRESHOLD_" + level,
                "AI_GUARD", "global", null, false, detail);
        log.warn("[AiBudgetMonitor] 全局 AI 调用预算达到 {}%：used={} budget={}", level, used, budget);
    }
}