package com.zest.mindforgeai.common.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 调用配额，对应 {@code mindforge.ai.quota.*}。
 * <p>
 * 这里限的是<b>成本</b>，不是「成功率」：每次真正发起模型调用就扣一次，
 * 调用失败也照样扣 —— 否则一个反复打超时的脚本可以无限烧 token。
 * <p>
 * 按场景分别配置的原因：一次简历解析和一次对话的 token 量差一个数量级，
 * 用同一个上限要么把聊天卡死，要么对解析毫无约束。
 * <p>
 * {@code <= 0} 表示该场景不限（本地开发 / 内部环境用）。
 *
 * @author crx
 * @since 2026-12-05
 */
@Data
@Component
@ConfigurationProperties(prefix = "mindforge.ai.quota")
public class AiQuotaProperties {

    /** 是否启用配额闸门。关掉只影响限流，不影响任何业务逻辑 */
    private boolean enabled = true;

    /** 未单独配置的场景走这个上限 */
    private int defaultDailyLimit = 200;

    /**
     * 场景 → 每用户每日上限。
     * <p>
     * key 用 {@code AiQuotaScene} 里的常量，配置里写小写也认（服务内部统一大写）。
     */
    private Map<String, Integer> dailyLimits = new LinkedHashMap<>();
}
