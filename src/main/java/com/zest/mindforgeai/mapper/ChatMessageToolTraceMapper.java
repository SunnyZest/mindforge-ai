package com.zest.mindforgeai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zest.mindforgeai.pojo.entity.ChatMessageToolTrace;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI 智能体工具调用轨迹 Mapper。
 *
 * @author crx
 * @since 2026-11-20
 */
@Mapper
public interface ChatMessageToolTraceMapper extends BaseMapper<ChatMessageToolTrace> {
}
