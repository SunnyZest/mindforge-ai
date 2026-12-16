package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.query.DateRangeSupport;
import com.zest.mindforgeai.mapper.AiUsageRecordMapper;
import com.zest.mindforgeai.pojo.vo.UsageByModelVO;
import com.zest.mindforgeai.pojo.vo.UsageDailyVO;
import com.zest.mindforgeai.pojo.vo.UsageSummaryVO;
import com.zest.mindforgeai.service.AdminUsageService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * @author crx
 * @since 2026-10-10
 */
@Service
public class AdminUsageServiceImpl implements AdminUsageService {

    private final AiUsageRecordMapper usageMapper;

    public AdminUsageServiceImpl(AiUsageRecordMapper usageMapper) {
        this.usageMapper = usageMapper;
    }

    @Override
    public UsageSummaryVO summary(LocalDate from, LocalDate to) {
        DateRangeSupport.DateRange range = DateRangeSupport.of(from, to);
        return usageMapper.selectSummary(range.from(), range.to());
    }

    @Override
    public List<UsageDailyVO> daily(LocalDate from, LocalDate to) {
        DateRangeSupport.DateRange range = DateRangeSupport.of(from, to);
        return usageMapper.selectDaily(range.from(), range.to());
    }

    @Override
    public List<UsageByModelVO> byModel(LocalDate from, LocalDate to) {
        DateRangeSupport.DateRange range = DateRangeSupport.of(from, to);
        return usageMapper.selectByModel(range.from(), range.to());
    }
}
