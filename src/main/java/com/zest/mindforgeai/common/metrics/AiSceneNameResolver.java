package com.zest.mindforgeai.common.metrics;

import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * AI 调用路径 → 场景名。
 * <p>
 * 不维护 17 个路径映射：去掉协议前缀后把非字母数字统一成下划线即可，
 * 例如 {@code /internal/ai/v1/resumes/parse} → {@code RESUMES_PARSE}。
 */
public final class AiSceneNameResolver {

    private static final String PREFIX = "/internal/ai/v1/";

    private AiSceneNameResolver() {
    }

    public static String fromPath(String path) {
        if (!StringUtils.hasText(path)) {
            return "UNKNOWN";
        }
        String name = path.trim();
        if (name.startsWith(PREFIX)) {
            name = name.substring(PREFIX.length());
        }
        name = name.replaceAll("[^A-Za-z0-9]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        return name.isEmpty() ? "UNKNOWN" : name.toUpperCase(Locale.ROOT);
    }
}