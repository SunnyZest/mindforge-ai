package com.zest.mindforgeai.service.support.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zest.mindforgeai.common.query.SortSupport;
import com.zest.mindforgeai.mapper.InterviewMapper;
import com.zest.mindforgeai.mapper.InterviewReportMapper;
import com.zest.mindforgeai.mapper.JobMapper;
import com.zest.mindforgeai.mapper.ResumeJobAnalysisMapper;
import com.zest.mindforgeai.mapper.ResumeMapper;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewReport;
import com.zest.mindforgeai.pojo.entity.Job;
import com.zest.mindforgeai.pojo.entity.Resume;
import com.zest.mindforgeai.pojo.entity.ResumeJobAnalysis;
import com.zest.mindforgeai.pojo.vo.JobKanbanCardVO;
import com.zest.mindforgeai.pojo.vo.JobKanbanColumnVO;
import com.zest.mindforgeai.pojo.vo.JobKanbanStatsVO;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 职位看板的读模型：分列卡片、统计和单卡片补全。 */
@Component
public class JobKanbanQuery {

    /** 看板 8 个流转阶段标准定义与显示名称 */
    public static final List<String> KANBAN_STAGES = List.of(
            "WISHLIST",
            "APPLIED",
            "SCREENING",
            "INTERVIEW_1",
            "INTERVIEW_2",
            "HR",
            "OFFER",
            "REJECTED"
    );

    public static final Map<String, String> STAGE_TITLES = Map.of(
            "WISHLIST", "心愿 / 待投递",
            "APPLIED", "已投递",
            "SCREENING", "初筛 / 笔试",
            "INTERVIEW_1", "技术一面",
            "INTERVIEW_2", "技术二面 / 终面",
            "HR", "HR 面 / 谈薪",
            "OFFER", "已获 Offer",
            "REJECTED", "未通过 / 已归档"
    );

    private final JobMapper jobMapper;
    private final ResumeMapper resumeMapper;
    private final ResumeJobAnalysisMapper resumeJobAnalysisMapper;
    private final InterviewMapper interviewMapper;
    private final InterviewReportMapper interviewReportMapper;

    public JobKanbanQuery(JobMapper jobMapper,
                          ResumeMapper resumeMapper,
                          ResumeJobAnalysisMapper resumeJobAnalysisMapper,
                          InterviewMapper interviewMapper,
                          InterviewReportMapper interviewReportMapper) {
        this.jobMapper = jobMapper;
        this.resumeMapper = resumeMapper;
        this.resumeJobAnalysisMapper = resumeJobAnalysisMapper;
        this.interviewMapper = interviewMapper;
        this.interviewReportMapper = interviewReportMapper;
    }

    public List<JobKanbanColumnVO> board(Long userId, String keyword) {
        String safeKeyword = SortSupport.escapeLike(keyword);

        LambdaQueryWrapper<Job> wrapper = new LambdaQueryWrapper<Job>()
                .eq(Job::getUserId, userId)
                .and(StringUtils.hasText(safeKeyword), w -> w
                        .like(Job::getTitle, safeKeyword).or()
                        .like(Job::getCompanyName, safeKeyword))
                .orderByAsc(Job::getNextActionAt)
                .orderByDesc(Job::getUpdatedAt)
                .orderByDesc(Job::getId);

        List<Job> allJobs = jobMapper.selectList(wrapper);
        if (allJobs.isEmpty()) {
            return KANBAN_STAGES.stream()
                    .map(st -> new JobKanbanColumnVO(st, STAGE_TITLES.getOrDefault(st, st), 0, List.of()))
                    .toList();
        }

        List<Long> jobIds = allJobs.stream().map(Job::getId).toList();
        Set<Long> resumeIds = allJobs.stream()
                .map(Job::getLinkedResumeId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());

        Map<Long, String> resumeNameMap = loadResumeNameMap(resumeIds);
        Map<Long, Double> matchScoreMap = loadMatchScoreMap(userId, jobIds);

        Map<Long, Integer> interviewCountMap = new HashMap<>();
        Map<Long, Double> bestScoreMap = new HashMap<>();
        loadInterviewStatMaps(userId, jobIds, interviewCountMap, bestScoreMap);

        return bucketIntoKanbanColumns(allJobs, resumeNameMap, matchScoreMap, interviewCountMap, bestScoreMap);
    }

    public JobKanbanStatsVO stats(Long userId) {
        List<Job> allJobs = jobMapper.selectList(new LambdaQueryWrapper<Job>()
                .select(Job::getId, Job::getApplicationStage, Job::getNextActionAt)
                .eq(Job::getUserId, userId));

        JobKanbanStatsVO stats = new JobKanbanStatsVO();
        stats.setTotalTracked((long) allJobs.size());

        long appliedCount = allJobs.stream()
                .filter(j -> !"WISHLIST".equalsIgnoreCase(j.getApplicationStage()))
                .count();
        stats.setAppliedCount(appliedCount);

        long interviewingCount = allJobs.stream()
                .filter(j -> {
                    String st = j.getApplicationStage();
                    return "INTERVIEW_1".equalsIgnoreCase(st)
                            || "INTERVIEW_2".equalsIgnoreCase(st)
                            || "HR".equalsIgnoreCase(st);
                })
                .count();
        stats.setInterviewingCount(interviewingCount);

        long offerCount = allJobs.stream()
                .filter(j -> "OFFER".equalsIgnoreCase(j.getApplicationStage()))
                .count();
        stats.setOfferCount(offerCount);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime in7Days = now.plusDays(7);
        long upcoming = allJobs.stream()
                .filter(j -> j.getNextActionAt() != null
                        && !j.getNextActionAt().isBefore(now)
                        && !j.getNextActionAt().isAfter(in7Days))
                .count();
        stats.setUpcomingScheduleCount(upcoming);

        return stats;
    }

    /** 单个职位更新后的卡片：补上关联简历名、匹配分和面试统计。 */
    public JobKanbanCardVO card(Job job) {
        Map<Long, String> resumeMap = new HashMap<>();
        if (job.getLinkedResumeId() != null) {
            Resume r = resumeMapper.selectById(job.getLinkedResumeId());
            if (r != null) {
                resumeMap.put(r.getId(), r.getName());
            }
        }

        Map<Long, Double> matchScoreMap = new HashMap<>();
        ResumeJobAnalysis a = resumeJobAnalysisMapper.selectOne(new LambdaQueryWrapper<ResumeJobAnalysis>()
                .select(ResumeJobAnalysis::getOverallScore)
                .eq(ResumeJobAnalysis::getUserId, job.getUserId())
                .eq(ResumeJobAnalysis::getJobId, job.getId())
                .isNotNull(ResumeJobAnalysis::getOverallScore)
                .orderByDesc(ResumeJobAnalysis::getOverallScore)
                .last("LIMIT 1"));
        if (a != null && a.getOverallScore() != null) {
            matchScoreMap.put(job.getId(), a.getOverallScore().doubleValue());
        }

        Map<Long, Integer> countMap = new HashMap<>();
        Map<Long, Double> bestScoreMap = new HashMap<>();
        List<Interview> ivs = interviewMapper.selectList(new LambdaQueryWrapper<Interview>()
                .select(Interview::getId, Interview::getJobId)
                .eq(Interview::getUserId, job.getUserId())
                .eq(Interview::getJobId, job.getId()));
        if (!ivs.isEmpty()) {
            countMap.put(job.getId(), ivs.size());
            List<Long> ivIds = ivs.stream().map(Interview::getId).toList();
            List<InterviewReport> reps = interviewReportMapper.selectList(new LambdaQueryWrapper<InterviewReport>()
                    .select(InterviewReport::getOverallScore)
                    .in(InterviewReport::getInterviewId, ivIds));
            for (InterviewReport rep : reps) {
                if (rep.getOverallScore() != null) {
                    bestScoreMap.merge(job.getId(), rep.getOverallScore().doubleValue(), Math::max);
                }
            }
        }

        return toCardVO(job, resumeMap, matchScoreMap, countMap, bestScoreMap);
    }

    private Map<Long, String> loadResumeNameMap(Set<Long> resumeIds) {
        Map<Long, String> map = new HashMap<>();
        if (!resumeIds.isEmpty()) {
            List<Resume> resumes = resumeMapper.selectList(new LambdaQueryWrapper<Resume>()
                    .select(Resume::getId, Resume::getName)
                    .in(Resume::getId, resumeIds));
            for (Resume r : resumes) {
                map.put(r.getId(), r.getName());
            }
        }
        return map;
    }

    private Map<Long, Double> loadMatchScoreMap(Long userId, List<Long> jobIds) {
        Map<Long, Double> map = new HashMap<>();
        List<ResumeJobAnalysis> analyses = resumeJobAnalysisMapper.selectList(new LambdaQueryWrapper<ResumeJobAnalysis>()
                .select(ResumeJobAnalysis::getJobId, ResumeJobAnalysis::getOverallScore)
                .eq(ResumeJobAnalysis::getUserId, userId)
                .in(ResumeJobAnalysis::getJobId, jobIds)
                .isNotNull(ResumeJobAnalysis::getOverallScore)
                .orderByDesc(ResumeJobAnalysis::getOverallScore));
        for (ResumeJobAnalysis a : analyses) {
            map.putIfAbsent(a.getJobId(), a.getOverallScore() == null ? null : a.getOverallScore().doubleValue());
        }
        return map;
    }

    private void loadInterviewStatMaps(Long userId, List<Long> jobIds,
                                       Map<Long, Integer> countMap, Map<Long, Double> bestScoreMap) {
        List<Interview> interviews = interviewMapper.selectList(new LambdaQueryWrapper<Interview>()
                .select(Interview::getId, Interview::getJobId)
                .eq(Interview::getUserId, userId)
                .in(Interview::getJobId, jobIds));
        if (interviews.isEmpty()) {
            return;
        }

        Map<Long, Long> interviewToJobMap = new HashMap<>();
        List<Long> interviewIds = new ArrayList<>();
        for (Interview iv : interviews) {
            if (iv.getJobId() == null) {
                continue;
            }
            countMap.merge(iv.getJobId(), 1, Integer::sum);
            interviewToJobMap.put(iv.getId(), iv.getJobId());
            interviewIds.add(iv.getId());
        }

        if (!interviewIds.isEmpty()) {
            List<InterviewReport> reports = interviewReportMapper.selectList(new LambdaQueryWrapper<InterviewReport>()
                    .select(InterviewReport::getInterviewId, InterviewReport::getOverallScore)
                    .in(InterviewReport::getInterviewId, interviewIds));
            for (InterviewReport rep : reports) {
                if (rep.getOverallScore() == null) {
                    continue;
                }
                Long jId = interviewToJobMap.get(rep.getInterviewId());
                if (jId != null) {
                    bestScoreMap.merge(jId, rep.getOverallScore().doubleValue(), Math::max);
                }
            }
        }
    }

    private List<JobKanbanColumnVO> bucketIntoKanbanColumns(List<Job> allJobs,
                                                            Map<Long, String> resumeNameMap,
                                                            Map<Long, Double> matchScoreMap,
                                                            Map<Long, Integer> countMap,
                                                            Map<Long, Double> bestScoreMap) {
        Map<String, List<JobKanbanCardVO>> columnCards = new HashMap<>();
        for (String st : KANBAN_STAGES) {
            columnCards.put(st, new ArrayList<>());
        }

        for (Job job : allJobs) {
            String stage = job.getApplicationStage();
            if (!KANBAN_STAGES.contains(stage)) {
                stage = "WISHLIST";
            }
            JobKanbanCardVO card = toCardVO(job, resumeNameMap, matchScoreMap, countMap, bestScoreMap);
            columnCards.get(stage).add(card);
        }

        return KANBAN_STAGES.stream()
                .map(st -> {
                    List<JobKanbanCardVO> list = columnCards.get(st);
                    return new JobKanbanColumnVO(st, STAGE_TITLES.getOrDefault(st, st), list.size(), list);
                })
                .toList();
    }

    private JobKanbanCardVO toCardVO(Job job,
                                     Map<Long, String> resumeNameMap,
                                     Map<Long, Double> matchScoreMap,
                                     Map<Long, Integer> interviewCountMap,
                                     Map<Long, Double> bestScoreMap) {
        JobKanbanCardVO card = new JobKanbanCardVO();
        card.setId(String.valueOf(job.getId()));
        card.setTitle(job.getTitle());
        card.setCompanyName(job.getCompanyName());
        card.setLocation(job.getLocation());
        card.setExperienceRequired(job.getExperienceRequired());
        card.setEducationRequired(job.getEducationRequired());
        card.setParseStatus(job.getParseStatus());
        String stage = job.getApplicationStage();
        card.setApplicationStage(KANBAN_STAGES.contains(stage) ? stage : "WISHLIST");
        if (job.getLinkedResumeId() != null) {
            card.setLinkedResumeId(String.valueOf(job.getLinkedResumeId()));
            card.setLinkedResumeName(resumeNameMap.get(job.getLinkedResumeId()));
        }
        card.setSalaryOffer(job.getSalaryOffer());
        card.setNextActionAt(job.getNextActionAt());
        card.setCrmNotes(job.getCrmNotes());
        card.setMatchScore(matchScoreMap.get(job.getId()));
        card.setInterviewCount(interviewCountMap.getOrDefault(job.getId(), 0));
        card.setBestInterviewScore(bestScoreMap.get(job.getId()));
        card.setCreatedAt(job.getCreatedAt());
        card.setUpdatedAt(job.getUpdatedAt());
        return card;
    }
}