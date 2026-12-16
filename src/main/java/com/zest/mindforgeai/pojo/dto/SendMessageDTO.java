package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 发送消息请求，对齐文档 §十八。
 *
 * @author crx
 * @since 2026-10-08
 */
@Schema(description = "发送消息")
@Data
public class SendMessageDTO {

    @Schema(description = "用户提问")
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 10000, message = "消息内容不能超过 10000 个字符")
    private String message;

    @Schema(description = "检索片段数，默认 8")
    @Min(value = 1, message = "topK 至少为 1")
    @Max(value = 50, message = "topK 最多为 50")
    private Integer topK = 8;

    /**
     * 是否重排序。
     * <p>
     * 传 true 会让 Python 侧先向量多召回、再用 RERANK 模型精排后收窄到 topK。
     * ⚠️ 未配置 RERANK 模型、或精排调用失败时会降级回向量序 ——
     * 这是有意的：精排是增强不是依赖，不能因为「排得不够准」让提问失败。
     */
    @Schema(description = "是否重排序（未配置 RERANK 模型或调用失败时 Python 侧降级回向量序）")
    private Boolean enableRerank = false;

    /**
     * 回答风格 id（来自 {@code GET /app/prompts?scene=RAG_CHAT}）。
     * <p>
     * 可空 = 用管理员设的默认风格。传了但那条已经下线/不可选时，
     * 由 AI 服务回退到默认 —— 用户上一次选的风格被管理员下线了，
     * 不该让他的提问直接失败。
     */
    @Schema(description = "回答风格 id，可空 = 默认风格")
    private String promptId;

    @Schema(description = "是否开启求职助手 Agent 模式（Function Calling 多工具调度 + Skills 渐进加载）")
    private Boolean enableAgent = false;

    /**
     * 是否开启深度思考（模型先输出推理 token 再回答）。
     * <p>
     * 默认关闭：开启后更慢、消耗更多 token，只适合复杂推理问题。
     * 仅用于对话；简历/职位解析等抽取接口由服务端决定，不受该字段影响。
     */
    @Schema(description = "是否开启深度思考（更慢、更耗 token，默认 false）")
    private Boolean enableThinking = false;
}
