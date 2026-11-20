package com.zest.mindforgeai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zest.mindforgeai.pojo.entity.SysAsyncTask;
import org.apache.ibatis.annotations.Mapper;

/**
 * 全局 AI 异步慢任务数据访问接口。
 *
 * @author crx
 * @since 2026-11-20
 */
@Mapper
public interface SysAsyncTaskMapper extends BaseMapper<SysAsyncTask> {
}
