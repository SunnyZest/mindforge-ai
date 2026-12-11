package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.AiQuotaProperties;
import com.zest.mindforgeai.pojo.vo.AiQuotaVO;
import com.zest.mindforgeai.service.AbuseGuardService;
import com.zest.mindforgeai.service.AiQuotaService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 基于 Redis 日计数器的配额实现。
 * <p>
 * key 里带日期，自然按天重置；TTL 设 2 天，跨天后旧 key 自动消失，
 * 不需要额外的清理任务。用 {@code INCR} 的返回值判超限，
 * 并发下也不会出现「两个请求同时看到 99 都放行」的窗口。
 *
 * @author crx
 * @since 2026-12-05
 */
@Slf4j
@Service
public class AiQuotaServiceImpl implements AiQuotaService {

    private static final String KEY_PREFIX = "mf:ai:quota:";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Duration KEY_TTL = Duration.ofDays(2);

    private final StringRedisTemplate redis;
    private final AiQuotaProperties properties;
    private final AbuseGuardService abuseGuardService;

    public AiQuotaServiceImpl(@Qualifier("guardStringRedisTemplate") StringRedisTemplate redis,
                              AiQuotaProperties properties,
                              AbuseGuardService abuseGuardService) {
        this.redis = redis;
        this.properties = properties;
        this.abuseGuardService = abuseGuardService;
    }

    @Override
    public void consume(String scene, Long userId) {
        // 分钟级限速、token 预算、全局预算、紧急开关都在这里统一前置。
        // 即使 quota.enabled=false，kill switch 仍然生效。
        abuseGuardService.assertAiAllowed(scene, userId);

        if (!properties.isEnabled() || userId == null) {
            return;
        }
        int limit = resolveLimit(scene);
        if (limit <= 0) {
            return;
        }

        String key = KEY_PREFIX + userId + ":" + scene + ":" + LocalDate.now().format(DAY);
        try {
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                return;
            }
            // 只在第一次设过期，后续不续期 —— 否则一直活跃的用户永远等不到重置
            if (count == 1L) {
                redis.expire(key, KEY_TTL);
            }
            if (count > limit) {
                log.warn("[method=consume] AI 配额超限 userId={} scene={} count={} limit={}",
                        userId, scene, count, limit);
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        "今日 AI 额度已用完（" + sceneLabel(scene) + " 每天 " + limit + " 次），请明天再试");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("[method=consume] 配额检查失败（Redis 不可用？），本次放行 userId={} scene={}",
                    userId, scene, e);
        }
    }

    private int resolveLimit(String scene) {
        if (scene == null) {
            return properties.getDefaultDailyLimit();
        }
        String normalized = scene.toUpperCase(Locale.ROOT);
        Integer configured = properties.getDailyLimits().get(normalized);
        if (configured == null) {
            configured = properties.getDailyLimits().get(normalized.toLowerCase(Locale.ROOT));
        }
        return configured != null ? configured : properties.getDefaultDailyLimit();
    }

    @Override
    public List<AiQuotaVO> currentUsage(Long userId) {
        if (!properties.isEnabled() || userId == null) {
            return List.of();
        }
        List<AiQuotaVO> result = new ArrayList<>(AiQuotaScene.ALL.size());
        try {
            for (String scene : AiQuotaScene.ALL) {
                int limit = resolveLimit(scene);
                String key = KEY_PREFIX + userId + ":" + scene + ":" + LocalDate.now().format(DAY);
                String raw = redis.opsForValue().get(key);
                int used = raw == null ? 0 : parseCount(raw);
                result.add(new AiQuotaVO()
                        .setScene(scene)
                        .setLabel(sceneLabel(scene))
                        .setUsed(used)
                        .setLimit(limit)
                        .setRemaining(limit <= 0 ? null : Math.max(0, limit - used)));
            }
            return result;
        } catch (Exception e) {
            // 额度展示是辅助信息，Redis 抖动时宁可不展示，也不能把首页带崩
            log.warn("[method=currentUsage] 读取 AI 配额失败，返回空列表 userId={}", userId, e);
            return List.of();
        }
    }

    private int parseCount(String raw) {
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String sceneLabel(String scene) {
        return switch (scene) {
            case "CHAT" -> "AI 对话";
            case "RAG_SEARCH" -> "知识库检索";
            case "RESUME_PARSE" -> "简历解析";
            case "RESUME_OPTIMIZE" -> "简历优化";
            case "JOB_PARSE" -> "职位解析";
            case "RESUME_MATCH" -> "岗位匹配分析";
            case "INTERVIEW_GENERATE" -> "面试出题";
            case "INTERVIEW_ANSWER" -> "面试作答评分";
            case "INTERVIEW_REPORT" -> "面试报告";
            case "SALARY_ESTIMATE" -> "薪资估算";
            case "INVITATION_EXTRACT" -> "面试邀约识别";
            default -> scene;
        };
    }
}
