package com.zest.mindforgeai.pojo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 能力成长曲线。
 * <p>
 * 只做读取聚合：面试报告分数趋势 + 错题掌握统计，不新增任何表。
 *
 * @author crx
 * @since 2026-11-26
 */
@Schema(description = "能力成长曲线")
@Data
@Accessors(chain = true)
public class GrowthTrendVO {

    @Schema(description = "统计区间（天）")
    private Integer rangeDays;

    @Schema(description = "按时间升序的得分点")
    private List<GrowthPoint> points;

    @Schema(description = "区间内有效报告数")
    private Integer interviewCount;

    @Schema(description = "最近一场综合得分")
    private Double latestScore;

    @Schema(description = "上一场综合得分")
    private Double previousScore;

    @Schema(description = "最近一场相对上一场的分差（正数=进步）")
    private Double delta;

    @Schema(description = "累计已答题目数")
    private Long totalAnswered;

    @Schema(description = "已掌握题目数（>=75 分）")
    private Long masteredCount;

    @Schema(description = "待攻克题目数（<75 分）")
    private Long weakCount;

    @Schema(description = "单题平均得分")
    private Double averageScore;

    @Schema(description = "单场面试的得分快照")
    @Data
    @Accessors(chain = true)
    public static class GrowthPoint {

        @Schema(description = "面试 id")
        private String interviewId;

        @Schema(description = "面试标题")
        private String title;

        @Schema(description = "日期（yyyy-MM-dd）")
        private String date;

        @Schema(description = "综合得分")
        private Double overallScore;

        @Schema(description = "技术深度")
        private Double technicalScore;

        @Schema(description = "沟通表达")
        private Double communicationScore;

        @Schema(description = "问题解决")
        private Double problemSolvingScore;

        @Schema(description = "工程规范")
        private Double engineeringScore;

        @Schema(description = "岗位契合")
        private Double jobFitScore;
    }
}
