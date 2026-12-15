package com.zest.mindforgeai.client.ai;

import java.time.Duration;

/**
 * Java → Python AI 服务的协议常量。
 * <p>
 * 路径、请求头、专用超时、SSE 前缀都集中在这里，避免后续拆领域 client 时
 * 每个类各抄一份、改一处漏一处。
 *
 * @author crx
 * @since 2026-12-14
 */
public final class AiServiceConstants {

    /** 服务间共享令牌头，值来自 {@code mindforge.ai-service.service-token}。 */
    public static final String HEADER_SERVICE_TOKEN = "X-Service-Token";

    /**
     * 链路 id 请求头。
     * <p>
     * Python 上报 AI 使用量时会把它带回来，这样从一条 traceId 就能反查
     * 这次调用消耗了多少 token（见 {@code ai_usage_record.request_id}）。
     */
    public static final String HEADER_TRACE_ID = "X-Trace-Id";

    /** 触发用户 id 请求头，供 Python 记账时知道「是谁触发的」。 */
    public static final String HEADER_USER_ID = "X-User-Id";

    public static final String PATH_CHAT = "/internal/ai/v1/rag/chat";
    public static final String PATH_CHAT_STREAM = "/internal/ai/v1/rag/chat/stream";
    public static final String PATH_SEARCH = "/internal/ai/v1/rag/search";
    public static final String PATH_RESUME_PARSE = "/internal/ai/v1/resumes/parse";
    public static final String PATH_RESUME_ANALYZE = "/internal/ai/v1/resumes/analyze";
    public static final String PATH_RESUME_MATCH = "/internal/ai/v1/resumes/match";
    public static final String PATH_SALARY_ESTIMATE = "/internal/ai/v1/salary/estimate";
    public static final String PATH_JOB_PARSE = "/internal/ai/v1/jobs/parse";
    public static final String PATH_INTERVIEW_GENERATE = "/internal/ai/v1/interviews/generate";
    public static final String PATH_INTERVIEW_ANALYZE = "/internal/ai/v1/interviews/analyze";
    public static final String PATH_INTERVIEW_REPORT = "/internal/ai/v1/interviews/report";
    public static final String PATH_URL_EXTRACT = "/internal/ai/v1/tools/url-extract";
    public static final String PATH_INVITATION_EXTRACT = "/internal/ai/v1/calendar/extract-invitation";
    public static final String PATH_STATUS = "/internal/ai/v1/status";
    public static final String PATH_CONFIG_EFFECTIVE = "/internal/ai/v1/config/effective";
    public static final String PATH_AGENT_MCP_DISCOVER = "/internal/ai/v1/agent/mcp/discover";
    public static final String PATH_AGENT_TOOL_TEST = "/internal/ai/v1/agent/tools/test";
    public static final String PATH_AGENT_CONFIG_REFRESH = "/internal/ai/v1/agent/config/refresh";
    public static final String PATH_AGENT_STATUS = "/internal/ai/v1/agent/status";

    /** 状态探测超时：必须短，不能沿用主客户端 660 秒的超时。 */
    public static final Duration PROBE_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    public static final Duration PROBE_READ_TIMEOUT = Duration.ofSeconds(3);

    /** 邀约抽取超时：必须略小于前端的 120 秒，让后端先返回可展示的错误。 */
    public static final Duration INVITATION_CONNECT_TIMEOUT = Duration.ofSeconds(3);
    public static final Duration INVITATION_READ_TIMEOUT = Duration.ofSeconds(115);

    /** 配置快照超时：读的是 Python 内存 dict，5 秒已经足够宽松。 */
    public static final Duration CONFIG_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    public static final Duration CONFIG_READ_TIMEOUT = Duration.ofSeconds(5);

    /** SSE 数据行前缀（Python 侧格式为 {@code data: {json}}）。 */
    public static final String SSE_DATA_PREFIX = "data:";

    private AiServiceConstants() {
    }
}