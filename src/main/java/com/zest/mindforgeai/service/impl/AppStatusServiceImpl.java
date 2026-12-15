package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.client.ai.platform.dto.AiStatus;
import com.zest.mindforgeai.client.ai.platform.dto.EffectiveConfigResponse;
import com.zest.mindforgeai.client.ai.platform.dto.EffectiveConfigScene;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.properties.AiGuardProperties;
import com.zest.mindforgeai.pojo.vo.AiStatusVO;
import com.zest.mindforgeai.service.AppStatusService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * AI 能力状态实现。
 *
 * @author crx
 * @since 2026-10-16
 */
@Slf4j
@Service
public class AppStatusServiceImpl implements AppStatusService {

    /** AI 服务连得上、模型密钥也配好了 */
    private static final String STATUS_READY = "READY";

    /** AI 服务活着，但模型没配全（缺 key）—— 所有 AI 功能都会报「未配置模型」 */
    private static final String STATUS_DEGRADED = "DEGRADED";

    /** AI 服务连不上 / 探测超时 */
    private static final String STATUS_OFFLINE = "OFFLINE";

    private static final String CACHE_KEY = "mf:app:ai-status";

    private final AiServiceClient aiClient;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final AiGuardProperties guardProperties;

    public AppStatusServiceImpl(AiServiceClient aiClient,
                                StringRedisTemplate redis,
                                ObjectMapper objectMapper,
                                AiGuardProperties guardProperties) {
        this.aiClient = aiClient;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.guardProperties = guardProperties;
    }

    @Override
    public AiStatusVO aiStatus() {
        int cacheSeconds = guardProperties.getAppStatusCacheSeconds();
        if (cacheSeconds > 0) {
            AiStatusVO cached = readCache();
            if (cached != null) {
                return cached;
            }
        }

        AiStatusVO vo = new AiStatusVO();

        try {
            AiStatus data = aiClient.status();
            boolean configured = Boolean.TRUE.equals(data.llmConfigured());

            vo.setStatus(configured ? STATUS_READY : STATUS_DEGRADED);
            vo.setLlmConfigured(configured);

            if (!configured) {
                log.warn("AI 服务在线但模型密钥未配置，所有 AI 功能都会失败");
            }
            // 配置来源只写日志，不返回给前端 —— 用户端不需要知道配置是管理端下发的还是环境变量兜底的
            log.debug("AI 状态探测：configured={} source={}", configured, data.configSource());

        } catch (Exception e) {
            // ★ 这里【绝对不能往外抛】。
            //   这是个给首页徽章用的探测接口：Python 挂了，首页必须照样能打开，
            //   只是徽章显示「离线」。往外抛的话，AI 服务一挂用户连首页都进不来 ——
            //   一个装饰性状态把整个产品拖下水，完全不成比例。
            log.warn("AI 服务状态探测失败，按离线处理：{}", e.getMessage());
            vo.setStatus(STATUS_OFFLINE);
            vo.setLlmConfigured(false);
        }

        if (cacheSeconds > 0) {
            writeCache(vo, cacheSeconds);
        }
        return vo;
    }

    /**
     * 首页状态徽章是公开/高频接口，每次直接打 Python 会被脚本当成免费探测入口。
     * 10 秒缓存足够让徽章「看起来实时」，又能把 Python 探测次数压到个位数/分钟。
     */
    private AiStatusVO readCache() {
        try {
            String json = redis.opsForValue().get(CACHE_KEY);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            return objectMapper.readValue(json, AiStatusVO.class);
        } catch (Exception e) {
            log.debug("读取 AI 状态缓存失败，按未命中处理：{}", e.getMessage());
            return null;
        }
    }

    private void writeCache(AiStatusVO vo, int cacheSeconds) {
        try {
            redis.opsForValue().set(CACHE_KEY,
                    objectMapper.writeValueAsString(vo),
                    Duration.ofSeconds(cacheSeconds));
        } catch (Exception e) {
            log.debug("写入 AI 状态缓存失败（不影响本次结果）：{}", e.getMessage());
        }
    }
}
