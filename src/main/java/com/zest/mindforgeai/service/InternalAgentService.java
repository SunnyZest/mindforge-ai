package com.zest.mindforgeai.service;

import com.zest.mindforgeai.pojo.vo.AgentRuntimeConfigVO;

import java.util.List;
import java.util.Map;

/**
 * 内部接口服务：向 Python Agent 下发运行态配置，并提供严格按 userId 隔离的业务只读回调。
 *
 * @author crx
 * @since 2026-11-18
 */
public interface InternalAgentService {

    /** 拉取全部已启用的 Agent 工具（含解密后的密钥头）与技能。 */
    AgentRuntimeConfigVO getRuntimeConfig();

    /** 查询指定用户的求职投递看板。 */
    List<Map<String, Object>> queryUserJobs(Long userId, String keyword, String stage, Integer daysAgo, Integer limit);

    /** 查询指定用户的单个岗位 JD 详情（严格校验归属）。 */
    Map<String, Object> getUserJobDetail(Long userId, Long jobId);

    /** 查询指定用户的简历列表与结构化摘要。 */
    List<Map<String, Object>> listUserResumes(Long userId, Integer limit);

    /** 查询指定用户的面试错题本统计与薄弱题列表。 */
    Map<String, Object> getUserMistakes(Long userId, String masteryStatus, Integer limit);
}
