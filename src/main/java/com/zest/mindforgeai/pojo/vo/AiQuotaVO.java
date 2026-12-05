package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 单个场景的 AI 配额使用情况。
 * <p>
 * 前端用它做「今日剩余额度」提示：用户被 42901 挡住之前，应该能先看到还剩多少。
 *
 * @author crx
 * @since 2026-12-05
 */
@Data
@Accessors(chain = true)
@Schema(description = "AI 配额使用情况")
public class AiQuotaVO {

    @Schema(description = "场景标识，如 CHAT / RESUME_OPTIMIZE")
    private String scene;

    @Schema(description = "场景中文名，前端直接展示")
    private String label;

    @Schema(description = "今日已用次数")
    private Integer used;

    @Schema(description = "每日上限；<= 0 表示不限")
    private Integer limit;

    @Schema(description = "今日剩余次数；不限时为 null")
    private Integer remaining;
}
