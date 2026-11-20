package com.zest.mindforgeai.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 用户全局后台 AI 慢任务实体（对应 user_ai_task 表）。
 *
 * @author crx
 * @since 2026-11-20
 */
@Data
@Accessors(chain = true)
@TableName("user_ai_task")
public class UserAiTask {

    /** 任务ID (UUID) */
    @TableId(type = IdType.INPUT)
    private String id;

    /** 所属用户ID */
    private Long userId;

    /** 业务去重唯一键 (如 resume-optimize:12, job-match:12:34) */
    private String taskKey;

    /** 任务类型: resume / match / interview / general */
    private String taskType;

    /** 任务展示标题 (如 简历 AI 深度优化（个人总结）) */
    private String title;

    /** 前端跳转目标路由 (如 /resumes/12) */
    private String targetRoute;

    /** 状态: RUNNING / SUCCESS / FAILED */
    private String status;

    /** 耗时秒数 */
    private Integer elapsedSeconds;

    /** 任务结果数据 JSON (仅在 SUCCESS 时存入) */
    private String resultJson;

    /** 失败错误信息 */
    private String errorMessage;

    /** 启动时间 */
    private LocalDateTime createdAt;

    /** 完成时间 */
    private LocalDateTime finishedAt;
}
