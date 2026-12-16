package com.zest.mindforgeai.service.support.invitation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractedEvent;
import com.zest.mindforgeai.mapper.JobMapper;
import com.zest.mindforgeai.pojo.entity.Job;
import com.zest.mindforgeai.pojo.vo.ExtractedJobEventVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 面试邀约抽取后的「不信 AI」处理：证据闸、枚举/时间校验、职位匹配与提示文案。
 * <p>
 * 模型返回的每个字段都必须能在原文里找到支撑片段，否则丢弃；
 * 时间、枚举、时长解析不了就置 null，不猜。
 */
@Slf4j
@Component
public class InvitationEventProcessor {

    /** 单次最多接受的候选条数，防模型把整段文字每句话都当成日程 */
    private static final int MAX_EVENTS = 20;

    /** 证据片段的最短长度：1 个字符几乎必然能在原文里找到，等于没校验 */
    private static final int MIN_EVIDENCE_LEN = 2;

    /** 邀约时间统一落在这个时区（ICS 的 Z 是 UTC，差 8 小时会体现在邮件提醒上） */
    private static final ZoneId ZONE_SHANGHAI = ZoneId.of("Asia/Shanghai");

    /** 走 OCR 的类型 —— 只用来决定要不要提示「识别可能有误差」 */
    private static final Set<String> IMAGE_FILE_TYPES = Set.of("PNG", "JPG");

    /** 与 {@code JobEventSaveDTO.eventType} 的白名单一致 */
    private static final Set<String> EVENT_TYPES =
            Set.of("WRITTEN_TEST", "INTERVIEW_1", "INTERVIEW_2", "HR", "OFFER_TALK", "OTHER");

    /** 与 {@code JobEventSaveDTO.eventMode} 的白名单一致 */
    private static final Set<String> EVENT_MODES = Set.of("ONSITE", "ONLINE", "PHONE");

    /** 公司名里常见的法律形式后缀 */
    private static final String[] COMPANY_SUFFIXES = {
            "股份有限公司", "有限责任公司", "有限公司", "集团", "公司",
    };

    /** 各字段的落库长度上限（对齐 job_event 列宽），超长直接截断而不是报错 */
    private static final int MAX_TITLE_LEN = 255;
    private static final int MAX_COMPANY_LEN = 255;
    private static final int MAX_POSITION_LEN = 255;
    private static final int MAX_LOCATION_LEN = 500;
    private static final int MAX_URL_LEN = 500;
    private static final int MAX_INTERVIEWER_LEN = 100;
    private static final int MAX_NOTE_LEN = 500;
    private static final int MAX_WARNING_LEN = 500;

    private final JobMapper jobMapper;

    public InvitationEventProcessor(JobMapper jobMapper) {
        this.jobMapper = jobMapper;
    }

    public ProcessedResult process(Long userId,
                                   List<InvitationExtractedEvent> rawEvents,
                                   String sourceText,
                                   boolean byFile,
                                   String fileType,
                                   boolean truncated) {
        String normalizedSource = normalizeForMatch(sourceText);
        List<Job> jobs = loadJobs(userId);
        List<ExtractedJobEventVO> events = new ArrayList<>();
        List<InvitationExtractedEvent> candidates = rawEvents == null ? List.of() : rawEvents;
        Stats stats = new Stats();

        for (InvitationExtractedEvent raw : candidates) {
            if (events.size() >= MAX_EVENTS) {
                log.warn("[method=extract] 邀约抽取返回超过限制已截断 userId={} maxEvents={}", userId, MAX_EVENTS);
                stats.truncatedEvents = true;
                break;
            }
            if (raw != null) {
                events.add(toVO(raw, normalizedSource, jobs, stats));
            }
        }

        String warning = buildWarning(byFile, fileType, events, stats, truncated);
        return new ProcessedResult(events, warning, stats.droppedFields);
    }

    public record ProcessedResult(List<ExtractedJobEventVO> events, String warning, int droppedFields) {}

    // ---------- 单条转换 ----------

    private ExtractedJobEventVO toVO(InvitationExtractedEvent raw,
                                     String normalizedSource,
                                     List<Job> jobs,
                                     Stats stats) {

        EvidenceGate gate = new EvidenceGate(normalizedSource, raw.evidence());

        ExtractedJobEventVO vo = new ExtractedJobEventVO();
        vo.setTitle(cut(gate.accept("title", raw.title()), MAX_TITLE_LEN));
        vo.setCompanyName(cut(gate.accept("companyName", raw.companyName()), MAX_COMPANY_LEN));
        vo.setPositionName(cut(gate.accept("positionName", raw.positionName()), MAX_POSITION_LEN));
        vo.setEventType(normalizeEnum(gate.accept("eventType", raw.eventType()), EVENT_TYPES));
        vo.setEventMode(normalizeEnum(gate.accept("eventMode", raw.eventMode()), EVENT_MODES));
        vo.setLocation(cut(gate.accept("location", raw.location()), MAX_LOCATION_LEN));
        vo.setDurationMinutes(parseDuration(gate.accept("durationMinutes",
                raw.durationMinutes() == null ? null : String.valueOf(raw.durationMinutes()))));

        LocalDateTime eventAt = parseEventAt(gate.accept("eventAt", raw.eventAt()));
        vo.setEventAt(eventAt);
        // eventAt 被丢了，derived 也就没有意义了 —— 不能让前端对着空时间显示「已换算」
        vo.setEventAtDerived(eventAt != null && Boolean.TRUE.equals(raw.eventAtDerived()));

        // 这三个字段不在前端证据契约里（模型不对它们回 evidence），只做长度截断；
        // 会议链接额外做一次主机名比对，避免模型编一个假地址让人进错会。
        vo.setMeetingUrl(keepMeetingUrl(raw.meetingUrl(), normalizedSource));
        vo.setInterviewer(cut(trimToNull(raw.interviewer()), MAX_INTERVIEWER_LEN));
        vo.setNote(cut(trimToNull(raw.note()), MAX_NOTE_LEN));

        vo.setEvidence(gate.keptEvidence());

        matchJob(vo, jobs);

        stats.droppedFields += gate.droppedCount();
        if (vo.getEventAt() == null) {
            stats.missingTime++;
        } else {
            if (vo.isEventAtDerived()) {
                stats.derivedTime++;
            }
            if (vo.getEventAt().isBefore(LocalDateTime.now())) {
                stats.pastTime++;
            }
        }
        if (vo.getMatchedJobId() == null) {
            stats.unmatchedJob++;
        }
        return vo;
    }

    /**
     * 把候选日程匹配到用户已有职位：公司强信号、岗位弱信号；
     * 匹配不上返回 null 让用户选，不按更新时间猜一个。
     */
    private void matchJob(ExtractedJobEventVO vo, List<Job> jobs) {
        String company = normalizeCompany(vo.getCompanyName());
        String position = normalizeForMatch(vo.getPositionName());

        List<Job> companyHits = new ArrayList<>();
        if (company.length() >= MIN_EVIDENCE_LEN) {
            for (Job job : jobs) {
                if (companyHit(company, normalizeCompany(job.getCompanyName()))) {
                    companyHits.add(job);
                }
            }
        }

        if (companyHits.size() == 1) {
            pick(vo, companyHits.get(0));
            return;
        }

        if (companyHits.size() > 1) {
            if (position.length() >= MIN_EVIDENCE_LEN) {
                List<Job> both = new ArrayList<>();
                for (Job job : companyHits) {
                    if (positionHit(position, normalizeForMatch(job.getTitle()))) {
                        both.add(job);
                    }
                }
                if (both.size() == 1) {
                    pick(vo, both.get(0));
                }
            }
            return;
        }

        // 公司没对上：只有「岗位唯一命中」才敢认，两条以上一律不猜
        if (position.length() < MIN_EVIDENCE_LEN) {
            return;
        }
        List<Job> positionHits = new ArrayList<>();
        for (Job job : jobs) {
            if (positionHit(position, normalizeForMatch(job.getTitle()))) {
                positionHits.add(job);
            }
        }
        if (positionHits.size() == 1) {
            pick(vo, positionHits.get(0));
        }
    }

    private void pick(ExtractedJobEventVO vo, Job job) {
        vo.setMatchedJobId(String.valueOf(job.getId()));
        vo.setMatchedJobTitle(job.getTitle());
    }

    private boolean companyHit(String a, String b) {
        return a.length() >= MIN_EVIDENCE_LEN && b.length() >= MIN_EVIDENCE_LEN
                && (a.contains(b) || b.contains(a));
    }

    private boolean positionHit(String a, String b) {
        return a.length() >= MIN_EVIDENCE_LEN && b.length() >= MIN_EVIDENCE_LEN
                && (a.contains(b) || b.contains(a));
    }

    // ---------- 提示文案 ----------

    private String buildWarning(boolean byFile, String fileType,
                                List<ExtractedJobEventVO> events, Stats stats, boolean truncated) {
        List<String> warnings = new ArrayList<>();

        if (truncated) {
            warnings.add("原文较长，只分析了前面一部分，后面可能有遗漏");
        }
        if (byFile && IMAGE_FILE_TYPES.contains(fileType)) {
            warnings.add("图片是文字识别（OCR）出来的，可能有错字，请逐项核对");
        }

        if (events.isEmpty()) {
            if (stats.droppedFields > 0) {
                warnings.add("识别出的内容在原文里都找不到依据，已全部丢弃 —— "
                        + "这段文字可能不是面试邀约，或者图片识别有误");
            } else {
                warnings.add("没有识别出明确的日程 —— 原文里可能没有具体时间，建议手动新建");
            }
        } else {
            if (stats.droppedFields > 0) {
                warnings.add(String.format("有 %d 处内容在原文里找不到依据，已丢弃，请手动补充",
                        stats.droppedFields));
            }
            if (stats.derivedTime > 0) {
                warnings.add(String.format(
                        "有 %d 条时间是按「明天」「下周三」这类说法推算的，请核对", stats.derivedTime));
            }
            if (stats.missingTime > 0) {
                warnings.add(String.format("有 %d 条日程没识别出时间，需要手动填写后才能导入",
                        stats.missingTime));
            }
            if (stats.unmatchedJob > 0) {
                warnings.add(String.format("有 %d 条日程没匹配到已有职位，需要手动选择",
                        stats.unmatchedJob));
            }
            if (stats.pastTime > 0) {
                warnings.add(String.format("有 %d 条日程的时间早于当前时间，请确认是不是往期邀约",
                        stats.pastTime));
            }
        }
        if (stats.truncatedEvents) {
            warnings.add(String.format("候选超过 %d 条，只保留了前面这些", MAX_EVENTS));
        }

        return warnings.isEmpty() ? null : cut(String.join("；", warnings), MAX_WARNING_LEN);
    }

    // ---------- 解析与归一 ----------

    /**
     * 时间解析：本地时间原样解析；带时区的换算到 Asia/Shanghai；解析不了返回 null，不猜。
     */
    private LocalDateTime parseEventAt(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String value = raw.trim().replace(' ', 'T');
        try {
            return LocalDateTime.parse(value);
        } catch (Exception ignored) {
            // 不是纯本地时间，继续尝试带时区的写法
        }
        try {
            return OffsetDateTime.parse(value)
                    .atZoneSameInstant(ZONE_SHANGHAI)
                    .toLocalDateTime();
        } catch (Exception e) {
            log.debug("邀约里的时间解析不了，按「原文没写」处理：{}", raw);
            return null;
        }
    }

    private Integer parseDuration(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            int minutes = Integer.parseInt(raw.trim());
            // 0 分钟的日程没有意义，1440 分钟（24 小时）是列上约定的上限
            return (minutes <= 0 || minutes > 1440) ? null : minutes;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String normalizeEnum(String raw, Set<String> allowed) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (allowed.contains(value)) {
            return value;
        }
        log.debug("邀约里的枚举值不在白名单内，按「原文没写」处理：{}", raw);
        return null;
    }

    /** 比对用的归一化：NFKC（全角转半角）+ 去掉所有空白 + 转小写。 */
    private static String normalizeForMatch(String raw) {
        if (raw == null) {
            return "";
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == ' ' || c == '　') {
                continue;
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** 公司名归一：通用归一后再剥掉法律形式后缀 */
    private String normalizeCompany(String raw) {
        String value = normalizeForMatch(raw);
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String suffix : COMPANY_SUFFIXES) {
                if (value.endsWith(suffix) && value.length() > suffix.length() + 1) {
                    value = value.substring(0, value.length() - suffix.length());
                    stripped = true;
                }
            }
        }
        return value;
    }

    /** 会议链接弱校验：主机名在原文里出现过才保留，否则视为编造。 */
    private String keepMeetingUrl(String raw, String normalizedSource) {
        String url = cut(trimToNull(raw), MAX_URL_LEN);
        if (url == null) {
            return null;
        }
        String host = hostOf(url);
        if (host != null && normalizedSource.contains(normalizeForMatch(host))) {
            return url;
        }
        if (normalizedSource.contains(normalizeForMatch(url))) {
            return url;
        }
        log.debug("会议链接在原文里找不到对应主机，已丢弃：{}", url);
        return null;
    }

    private static String hostOf(String url) {
        try {
            URI uri = new URI(url);
            if (uri.getHost() != null) {
                return uri.getHost();
            }
            return new URI("http://" + url).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- 小工具 ----------

    private List<Job> loadJobs(Long userId) {
        return jobMapper.selectList(new LambdaQueryWrapper<Job>()
                .select(Job::getId, Job::getTitle, Job::getCompanyName)
                .eq(Job::getUserId, userId)
                .eq(Job::getStatus, 1)
                .orderByDesc(Job::getUpdatedAt)
                .last("LIMIT 200"));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String cut(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 一次抽取的统计，只用于拼提示文案 */
    private static final class Stats {
        private int droppedFields;
        private int missingTime;
        private int derivedTime;
        private int unmatchedJob;
        private int pastTime;
        private boolean truncatedEvents;
    }

    /** 每条候选日程建一个证据闸：值为空、证据为空、证据不在原文里，三者任一都丢弃。 */
    private static final class EvidenceGate {

        private final String normalizedSource;
        private final Map<String, String> evidence;
        private final Map<String, String> kept = new LinkedHashMap<>();
        private int droppedCount;

        EvidenceGate(String normalizedSource, Map<String, String> evidence) {
            this.normalizedSource = normalizedSource;
            this.evidence = evidence == null ? Map.of() : evidence;
        }

        String accept(String field, String value) {
            if (!StringUtils.hasText(value)) {
                return null;
            }
            String snippet = normalizeForMatch(evidence.get(field));
            if (snippet.length() < MIN_EVIDENCE_LEN || !normalizedSource.contains(snippet)) {
                droppedCount++;
                return null;
            }
            kept.put(field, evidence.get(field));
            return value.trim();
        }

        Map<String, String> keptEvidence() {
            return kept;
        }

        int droppedCount() {
            return droppedCount;
        }
    }
}