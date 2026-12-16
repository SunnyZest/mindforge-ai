package com.zest.mindforgeai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zest.mindforgeai.pojo.dto.PerfBucketCountRow;
import com.zest.mindforgeai.pojo.dto.PerfTotalsRow;
import com.zest.mindforgeai.pojo.entity.PerfMetricBucket;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 性能耗时分钟桶。聚合查询见 resources/mapper/PerfMetricBucketMapper.xml。 */
@Mapper
public interface PerfMetricBucketMapper extends BaseMapper<PerfMetricBucket> {

    /** 落库时锁住同一分钟同一指标的已有行，避免多实例重复累加。 */
    PerfMetricBucket selectForUpdate(@Param("type") String type,
                                     @Param("name") String name,
                                     @Param("bucketStart") LocalDateTime bucketStart);

    int deleteBefore(@Param("threshold") LocalDateTime threshold);

    List<PerfTotalsRow> selectTotalsByType(@Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to);

    List<PerfTotalsRow> selectTotalsByName(@Param("type") String type,
                                           @Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to);

    List<PerfTotalsRow> selectTotalsByTime(@Param("type") String type,
                                           @Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to,
                                           @Param("hourly") boolean hourly);

    List<PerfBucketCountRow> selectBucketCountsByType(@Param("from") LocalDateTime from,
                                                       @Param("to") LocalDateTime to);

    List<PerfBucketCountRow> selectBucketCountsByName(@Param("type") String type,
                                                      @Param("from") LocalDateTime from,
                                                      @Param("to") LocalDateTime to);

    List<PerfBucketCountRow> selectBucketCountsByTime(@Param("type") String type,
                                                      @Param("from") LocalDateTime from,
                                                      @Param("to") LocalDateTime to,
                                                      @Param("hourly") boolean hourly);
}