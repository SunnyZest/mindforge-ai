package com.zest.mindforgeai.common.query;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 管理端统计接口的日期区间解析。
 * <p>
 * {@code to} 是用户想看的最后一天（含），换算成时间戳取次日零点，保持左闭右开：
 * 直接用 {@code to.atTime(23,59,59)} 会漏掉最后一秒里的记录。
 */
public final class DateRangeSupport {

    /** 不传日期时默认看最近 7 天（含今天）。 */
    public static final int DEFAULT_DAYS = 7;

    private DateRangeSupport() {
    }

    public static DateRange of(LocalDate from, LocalDate to) {
        return of(from, to, DEFAULT_DAYS, 0);
    }

    /**
     * @param maxDays 最大可查天数；<=0 表示不限制
     */
    public static DateRange of(LocalDate from, LocalDate to, int defaultDays, int maxDays) {
        LocalDate end = to != null ? to : LocalDate.now();
        LocalDate start = from != null ? from : end.minusDays(defaultDays - 1L);

        if (start.isAfter(end)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "开始日期不能晚于结束日期");
        }
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (maxDays > 0 && days > maxDays) {
            throw new BizException(ErrorCode.PARAM_INVALID, "查询范围不能超过 " + maxDays + " 天");
        }
        return new DateRange(start.atStartOfDay(), end.plusDays(1).atStartOfDay());
    }

    /** 左闭右开的时间区间。 */
    public record DateRange(LocalDateTime from, LocalDateTime to) {
    }
}