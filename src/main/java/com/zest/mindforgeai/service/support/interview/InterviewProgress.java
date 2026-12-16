package com.zest.mindforgeai.service.support.interview;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 一场面试的作答进度；列表查询时一次聚合，避免 N+1。 */
public record InterviewProgress(int total, int answered, BigDecimal scoreSum) {

    /** 没有作答时返回 null，而不是 0。 */
    public Double average() {
        if (answered == 0) {
            return null;
        }
        return scoreSum.divide(BigDecimal.valueOf(answered), 2, RoundingMode.HALF_UP)
                .doubleValue();
    }
}