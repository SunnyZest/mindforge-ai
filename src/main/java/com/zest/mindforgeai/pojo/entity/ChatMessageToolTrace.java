package com.zest.mindforgeai.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * AI 智能体工具调用轨迹实体（对应 chat_message_tool_trace 垂直分表）。
 *
 * @author crx
 * @since 2026-11-20
 */
@Data
@Accessors(chain = true)
@TableName("chat_message_tool_trace")
public class ChatMessageToolTrace {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联 chat_message.id */
    private Long messageId;

    /** 调用的工具唯一英文标识 (如 query_knowledge_base, match_job) */
    private String toolName;

    /** 前端展示的友好名称 (如 企业智库检索, 职位JD对齐) */
    private String displayName;

    /** 执行状态: running / success / failed */
    private String toolStatus;

    /** 入参轻量摘要(建议截断至 200 字以内) */
    private String inputSummary;

    /** 出参轻量摘要(建议截断至 300 字以内，严禁存全文) */
    private String outputSummary;

    /** 执行耗时(毫秒) */
    private Integer costMs;

    /** 多工具调用执行顺序号 (1, 2, 3...) */
    private Integer stepOrder;

    /** 记录时间 */
    private LocalDateTime createdAt;
}
