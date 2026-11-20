package com.zest.mindforgeai.api;

import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.support.AbstractApiTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 智能体工具轨迹独立垂直分表存储（chat_message_tool_trace）集成测试。
 *
 * @author crx
 * @since 2026-11-20
 */
@DisplayName("AI 智能体工具调用轨迹垂直分表")
class ChatMessageToolTraceApiTest extends AbstractApiTest {

    private static final String CONVERSATION_PATH = "/app/conversations";

    private String token;

    @BeforeEach
    void setUp() {
        token = loginAsUser();
    }

    private long createConversation(String title) {
        return post(CONVERSATION_PATH, token, Map.of("title", title))
                .assertSuccess().data().path("conversationId").asLong();
    }

    @Test
    @DisplayName("Agent 多工具调用：工具轨迹正确落库至 chat_message_tool_trace 垂直分表")
    void agentToolTracePersistsToSubTable() {
        long conversationId = createConversation("工具轨迹分表测试");

        List<AiServiceClient.ToolTraceItem> mockTraces = List.of(
                new AiServiceClient.ToolTraceItem("call_1", "query_user_jobs", "查询求职看板",
                        "BUILTIN", Map.of("keyword", "后端"), true, 45, "找到 3 个相关职位", 1),
                new AiServiceClient.ToolTraceItem("call_2", "search_knowledge_base", "智库检索",
                        "BUILTIN", Map.of("query", "分布式事务"), true, 120, "命中 2 条高频考点", 2)
        );

        when(aiServiceClient.chat(any())).thenReturn(new AiServiceClient.ChatData(
                "已为您查询到投递职位与相关考点",
                List.of(),
                false,
                true,
                false,
                mockTraces
        ));

        var sendRes = post(CONVERSATION_PATH + "/" + conversationId + "/messages", token, Map.of(
                "message", "帮我看下投递的后端岗位和考点",
                "enableAgent", true
        )).assertSuccess();

        String messageId = sendRes.str("messageId");
        assertThat(messageId).isNotBlank();

        // 1. 验证垂直分表 chat_message_tool_trace 插入了两条数据
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ?",
                Integer.class, Long.valueOf(messageId));
        assertThat(count).isEqualTo(2);

        // 2. 验证各字段映射对齐
        var rows = jdbc.queryForList(
                "SELECT * FROM chat_message_tool_trace WHERE message_id = ? ORDER BY step_order ASC",
                Long.valueOf(messageId));
        assertThat(rows).hasSize(2);

        var firstRow = rows.get(0);
        assertThat(firstRow.get("tool_name")).isEqualTo("query_user_jobs");
        assertThat(firstRow.get("display_name")).isEqualTo("查询求职看板");
        assertThat(firstRow.get("tool_status")).isEqualTo("success");
        assertThat(firstRow.get("cost_ms")).isEqualTo(45);
        assertThat(firstRow.get("step_order")).isEqualTo(1);
        assertThat(firstRow.get("output_summary")).isEqualTo("找到 3 个相关职位");

        var secondRow = rows.get(1);
        assertThat(secondRow.get("tool_name")).isEqualTo("search_knowledge_base");
        assertThat(secondRow.get("cost_ms")).isEqualTo(120);

        // 3. 验证会话详情接口批量查询反装，返回前端契约字段
        var detailRes = get(CONVERSATION_PATH + "/" + conversationId, token).assertSuccess().data();
        var assistantMsg = detailRes.path("messages").get(1);
        var toolTraceArray = assistantMsg.path("toolTrace");
        assertThat(toolTraceArray).hasSize(2);

        var firstItem = toolTraceArray.get(0);
        // 对齐前端 ChatToolTraceItem 强类型契约
        assertThat(firstItem.path("name").asText()).isEqualTo("query_user_jobs");
        assertThat(firstItem.path("displayName").asText()).isEqualTo("查询求职看板");
        assertThat(firstItem.path("status").asText()).isEqualTo("success");
        assertThat(firstItem.path("outputSummary").asText()).isEqualTo("找到 3 个相关职位");
        assertThat(firstItem.path("costMs").asInt()).isEqualTo(45);
        // 同时兼容老字段
        assertThat(firstItem.path("toolName").asText()).isEqualTo("query_user_jobs");
        assertThat(firstItem.path("durationMs").asInt()).isEqualTo(45);
    }

    @Test
    @DisplayName("截断安全防护：超长入参与出参严格截断至 200/300 字，防止 DB 溢出页异常")
    void toolTraceTruncatesLongSummary() {
        long conversationId = createConversation("超长轨迹截断测试");

        String longArg = "A".repeat(600);
        String longOutput = "B".repeat(1200);

        List<AiServiceClient.ToolTraceItem> mockTraces = List.of(
                new AiServiceClient.ToolTraceItem("call_long", "heavy_tool", "超大输出工具",
                        "BUILTIN", Map.of("content", longArg), true, 80, longOutput, 1)
        );

        when(aiServiceClient.chat(any())).thenReturn(new AiServiceClient.ChatData(
                "处理完成",
                List.of(),
                false,
                true,
                false,
                mockTraces
        ));

        var sendRes = post(CONVERSATION_PATH + "/" + conversationId + "/messages", token, Map.of(
                "message", "执行超长输出工具",
                "enableAgent", true
        )).assertSuccess();

        String messageId = sendRes.str("messageId");
        var row = jdbc.queryForMap(
                "SELECT input_summary, output_summary FROM chat_message_tool_trace WHERE message_id = ?",
                Long.valueOf(messageId));

        String inputSummary = (String) row.get("input_summary");
        String outputSummary = (String) row.get("output_summary");

        assertThat(inputSummary).isNotNull();
        assertThat(inputSummary.length()).isLessThanOrEqualTo(200);

        assertThat(outputSummary).isNotNull();
        assertThat(outputSummary.length()).isLessThanOrEqualTo(300);
    }

    @Test
    @DisplayName("级联删除：删除会话时同步物理清理 chat_message_tool_trace 记录")
    void deleteConversationCascadesToolTrace() {
        long conversationId = createConversation("级联删除轨迹测试");

        when(aiServiceClient.chat(any())).thenReturn(new AiServiceClient.ChatData(
                "回答完毕",
                List.of(),
                false,
                true,
                false,
                List.of(new AiServiceClient.ToolTraceItem("call_del", "test_tool", "测试工具",
                        "BUILTIN", Map.of(), true, 10, "ok", 1))
        ));

        var sendRes = post(CONVERSATION_PATH + "/" + conversationId + "/messages", token, Map.of(
                "message", "你好",
                "enableAgent", true
        )).assertSuccess();

        String messageId = sendRes.str("messageId");
        Integer beforeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ?",
                Integer.class, Long.valueOf(messageId));
        assertThat(beforeCount).isEqualTo(1);

        // 删除会话
        delete(CONVERSATION_PATH + "/" + conversationId, token).assertSuccess();

        // 验证轨迹记录已被物理清理
        Integer afterCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ?",
                Integer.class, Long.valueOf(messageId));
        assertThat(afterCount).isEqualTo(0);
    }
}
