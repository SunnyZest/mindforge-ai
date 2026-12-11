package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * AI 成本防护状态（管理端运维用）。
 *
 * @author crx
 * @since 2026-12-10
 */
@Data
@Accessors(chain = true)
@Schema(description = "AI 成本防护状态")
public class AiGuardStatusVO {

    @Schema(description = "防护总开关")
    private Boolean enabled;

    @Schema(description = "紧急停用开关是否打开")
    private Boolean killSwitch;

    @Schema(description = "停用原因（可空）")
    private String killSwitchReason;

    @Schema(description = "全局今日已消耗 token")
    private Long globalTokensUsed;

    @Schema(description = "全局每日 token 预算")
    private Long globalTokenBudget;

    @Schema(description = "全局今日已调用次数")
    private Long globalCallsUsed;

    @Schema(description = "全局每日调用预算")
    private Long globalCallBudget;

    @Schema(description = "单用户每日 token 预算")
    private Long perUserTokenBudget;

    @Schema(description = "guard Redis 模式：DEDICATED 独立实例 / MAIN_FALLBACK 回退主 Redis")
    private String guardRedisMode;

    @Schema(description = "统计日期 yyyy-MM-dd")
    private String day;
}