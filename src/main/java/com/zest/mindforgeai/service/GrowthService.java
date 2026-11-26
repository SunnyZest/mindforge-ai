package com.zest.mindforgeai.service;

import com.zest.mindforgeai.pojo.vo.GrowthTrendVO;

/**
 * 用户能力成长曲线。
 *
 * @author crx
 * @since 2026-11-26
 */
public interface GrowthService {

    /**
     * 聚合当前用户最近 {@code days} 天的面试得分趋势与错题掌握情况。
     *
     * @param days 统计区间，服务端会夹在 7~365 之间
     */
    GrowthTrendVO trend(int days);
}
