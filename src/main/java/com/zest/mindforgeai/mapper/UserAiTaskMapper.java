package com.zest.mindforgeai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zest.mindforgeai.pojo.entity.UserAiTask;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户全局后台 AI 慢任务 Mapper。
 *
 * @author crx
 * @since 2026-11-20
 */
@Mapper
public interface UserAiTaskMapper extends BaseMapper<UserAiTask> {
}
