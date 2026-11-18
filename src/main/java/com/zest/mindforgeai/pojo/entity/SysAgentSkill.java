package com.zest.mindforgeai.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Agent 渐进式领域技能表（Skills）。
 *
 * @author crx
 * @since 2026-11-18
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("sys_agent_skill")
@Schema(description = "Agent 渐进式领域技能表")
public class SysAgentSkill implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @Schema(description = "技能唯一编码")
    private String code;

    @Schema(description = "技能名称")
    private String name;

    @Schema(description = "触发场景摘要（渐进式加载：首轮仅注入摘要）")
    private String description;

    @Schema(description = "完整 SOP 执行手册 Markdown")
    private String instructionMarkdown;

    @Schema(description = "推荐搭配的工具编码（逗号分隔）")
    private String recommendedTools;

    @Schema(description = "1 系统内置 / 0 管理员自定义")
    private Integer isBuiltin;

    @Schema(description = "1 启用 / 0 禁用")
    private Integer status;

    @Schema(description = "排序，越小越靠前")
    private Integer sortOrder;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
