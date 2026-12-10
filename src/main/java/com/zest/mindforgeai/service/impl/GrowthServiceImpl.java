package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.InterviewReportMapper;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewReport;
import com.zest.mindforgeai.pojo.vo.GrowthTrendVO;
import com.zest.mindforgeai.pojo.vo.InterviewMistakeStatsVO;
import com.zest.mindforgeai.service.GrowthService;
import com.zest.mindforgeai.service.InterviewService;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 能力成长曲线实现。
 * <p>
 * 数据全部来自已有表：{@code interview} + {@code interview_report} + {@code interview_question}，
 * 不新增存储、不调用模型。分数点按报告生成时间升序，最多保留最近 30 场。
 *
 * @author crx
 * @since 2026-11-26
 */
@Slf4j
@Service
public class GrowthServiceImpl implements GrowthService {

    /** 曲线最多展示的场次 —— 手机屏幕放不下更多，也避免响应体过大 */
    private static final int MAX_POINTS = 30;

    /** 单次最多扫描的面试数，防止历史数据特别多时 IN 条件过长 */
    private static final int MAX_SCAN = 50;

    private static final String STATUS_FINISHED = "FINISHED";

    private final InterviewMapper interviewMapper;
    private final InterviewReportMapper reportMapper;
    private final InterviewService interviewService;

    public GrowthServiceImpl(InterviewMapper interviewMapper,
                             InterviewReportMapper reportMapper,
                             InterviewService interviewService) {
        this.interviewMapper = interviewMapper;
        this.reportMapper = reportMapper;
        this.interviewService = interviewService;
    }

    @Override
    public GrowthTrendVO trend(int days) {
        int safeDays = Math.max(7, Math.min(days, 365));
        Long userId = SecurityUtils.getUserId();
        LocalDateTime from = LocalDateTime.now().minusDays(safeDays);

        GrowthTrendVO vo = new GrowthTrendVO().setRangeDays(safeDays);

        // 错题掌握情况是「全量累计」，不随查询区间变化 —— 用户看的是总进度
        InterviewMistakeStatsVO stats = interviewService.getMistakeStats();
        vo.setTotalAnswered(stats.getTotalAnswered())
                .setMasteredCount(stats.getMasteredCount())
                .setWeakCount(stats.getWeakCount())
                .setAverageScore(stats.getAverageScore());

        List<Interview> interviews = interviewMapper.selectList(new LambdaQueryWrapper<Interview>()
                .select(Interview::getId, Interview::getTitle,
                        Interview::getFinishedAt, Interview::getCreatedAt)
                .eq(Interview::getUserId, userId)
                .eq(Interview::getStatus, STATUS_FINISHED)
                .and(w -> w.ge(Interview::getFinishedAt, from)
                        .or()
                        .ge(Interview::getCreatedAt, from))
                .orderByDesc(Interview::getFinishedAt)
                .last("LIMIT " + MAX_SCAN));

        if (interviews == null || interviews.isEmpty()) {
            return vo.setPoints(List.of()).setInterviewCount(0);
        }
        // 上面按倒序取最近 N 场，这里翻回升序，曲线才是从左到右变强
        Collections.reverse(interviews);

        List<Long> interviewIds = interviews.stream().map(Interview::getId).toList();
        Map<Long, InterviewReport> reportMap = reportMapper.selectList(
                        new LambdaQueryWrapper<InterviewReport>()
                                .in(InterviewReport::getInterviewId, interviewIds))
                .stream()
                .collect(Collectors.toMap(InterviewReport::getInterviewId, Function.identity(), (a, b) -> a));

        List<GrowthTrendVO.GrowthPoint> points = new ArrayList<>();
        for (Interview interview : interviews) {
            InterviewReport report = reportMap.get(interview.getId());
            if (report == null || report.getOverallScore() == null) {
                continue;
            }
            LocalDateTime scoredAt = report.getCreatedAt() != null
                    ? report.getCreatedAt()
                    : (interview.getFinishedAt() != null
                    ? interview.getFinishedAt()
                    : interview.getCreatedAt());

            points.add(new GrowthTrendVO.GrowthPoint()
                    .setInterviewId(String.valueOf(interview.getId()))
                    .setTitle(interview.getTitle())
                    .setDate(scoredAt == null ? null : scoredAt.toLocalDate().toString())
                    .setOverallScore(toDouble(report.getOverallScore()))
                    .setTechnicalScore(toDouble(report.getTechnicalScore()))
                    .setCommunicationScore(toDouble(report.getCommunicationScore()))
                    .setProblemSolvingScore(toDouble(report.getProblemSolvingScore()))
                    .setEngineeringScore(toDouble(report.getEngineeringScore()))
                    .setJobFitScore(toDouble(report.getJobFitScore())));
        }

        if (points.size() > MAX_POINTS) {
            points = new ArrayList<>(points.subList(points.size() - MAX_POINTS, points.size()));
        }

        vo.setPoints(points).setInterviewCount(points.size());
        if (!points.isEmpty()) {
            Double latest = points.get(points.size() - 1).getOverallScore();
            vo.setLatestScore(latest);
            if (points.size() >= 2 && latest != null) {
                Double previous = points.get(points.size() - 2).getOverallScore();
                vo.setPreviousScore(previous);
                if (previous != null) {
                    vo.setDelta(BigDecimal.valueOf(latest - previous)
                            .setScale(1, RoundingMode.HALF_UP)
                            .doubleValue());
                }
            }
        }

        log.info("成长曲线 userId={} days={} 场次={} 最近得分={} 分差={}",
                userId, safeDays, points.size(), vo.getLatestScore(), vo.getDelta());
        return vo;
    }

    /** 分数统一保留 1 位小数，和历史展示口径一致 */
    private Double toDouble(BigDecimal value) {
        if (value == null) {
            return null;
        }
        return value.setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}
