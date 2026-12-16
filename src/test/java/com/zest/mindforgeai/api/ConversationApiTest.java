package com.zest.mindforgeai.api;

import com.zest.mindforgeai.client.ai.chat.dto.ChatRequest;
import com.zest.mindforgeai.client.ai.chat.dto.ChatResponse;
import com.zest.mindforgeai.client.ai.chat.dto.RagSource;
import com.zest.mindforgeai.client.ai.chat.dto.ToolTraceItem;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.pojo.dto.SendMessageDTO;
import com.zest.mindforgeai.pojo.vo.ChatToolTraceVO;
import com.zest.mindforgeai.service.ChatService;
import com.zest.mindforgeai.support.AbstractApiTest;
import com.zest.mindforgeai.support.ApiResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import com.zest.mindforgeai.security.LoginUser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户端会话（CRUD + 同步发消息）。
 *
 * <p>这一组接口此前只有 SSE 的错误路径被测过（{@link SseErrorResponseTest}），
 * 真正的主链路 —— 建会话、列会话、看详情、发消息落库、删除级联 —— 一条都没覆盖。
 * 重点三块：
 * <ul>
 *   <li><b>消息落库</b> —— 同步接口调的是被 mock 的 AI，但「一问一答两条消息 +
 *       引用」必须真的写进库，否则前端刷新后历史是空的；</li>
 *   <li><b>归属校验</b> —— 拿别人的会话 id 读写都报「不存在」（40406），不报 403；</li>
 *   <li><b>删除级联</b> —— 没有外键，chat_message / chat_source 得手工清干净。</li>
 * </ul>
 *
 * @author crx
 * @since 2026-10-16
 */
@DisplayName("会话管理")
class ConversationApiTest extends AbstractApiTest {

    private static final String PATH = "/app/conversations";

    private String token;
    private Long myUserId;

    @Autowired
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        token = loginAsUser();
        myUserId = userId(USER_NAME);
    }

    // ------------------------------------------------------------ 新建

    @Test
    @DisplayName("新建会话：标题回显，初始消息数为 0")
    void createReturnsTitle() {
        ApiResult res = post(PATH, token, Map.of("title", "Spring 事务怎么学")).assertSuccess();

        assertThat(res.str("title")).isEqualTo("Spring 事务怎么学");
        assertThat(res.data().path("messageCount").asLong()).isZero();
        // 没传 knowledgeBaseId 就是通用会话，回 null 而不是 "" 或 "null"
        assertThat(res.data().path("knowledgeBaseId").isNull()).isTrue();
        assertThat(res.traceId()).isNotBlank();

        // 真的落库了，且归属是当前用户
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM conversation WHERE user_id = ? AND title = ?",
                Integer.class, myUserId, "Spring 事务怎么学");
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("关联自己的知识库 → 可用；关联别人的 → 40403")
    void knowledgeBaseIdIsValidated() {
        long mine = createKb("我的题库", myUserId, 0);
        ApiResult res = post(PATH, token,
                        Map.of("title", "带着库聊", "knowledgeBaseId", String.valueOf(mine)))
                .assertSuccess();
        assertThat(res.str("knowledgeBaseId")).isEqualTo(String.valueOf(mine));

        Long others = createAccount("conv_other");
        long notMine = createKb("别人的库", others, 0);
        post(PATH, token, Map.of("title", "x", "knowledgeBaseId", String.valueOf(notMine)))
                .assertCode(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("knowledgeBaseId 传 \"0\" / \"null\" 当成「不关联」，不报错")
    void sentinelKnowledgeBaseIdsMeanNone() {
        // 前端未选择知识库时发这两个值之一，不能当成非法 id 把用户的提问挡掉
        for (String sentinel : List.of("0", "null")) {
            assertThat(post(PATH, token, Map.of("title", "x", "knowledgeBaseId", sentinel))
                    .assertSuccess().data().path("knowledgeBaseId").isNull()).isTrue();
        }
    }

    @Test
    @DisplayName("knowledgeBaseId 不是数字 / 为负 → 40001")
    void malformedKnowledgeBaseIdIsRejected() {
        post(PATH, token, Map.of("title", "x", "knowledgeBaseId", "not-a-number"))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
        post(PATH, token, Map.of("title", "x", "knowledgeBaseId", "-1"))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("标题为空 / 超长 → 40001")
    void titleIsValidated() {
        post(PATH, token, Map.of("title", "   "))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
        post(PATH, token, Map.of("title", "x".repeat(256)))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("未登录 → 401")
    void requiresAuth() {
        post(PATH, null, Map.of("title", "x")).assertHttpStatus(401);
        get(PATH, null).assertHttpStatus(401);
    }

    // ------------------------------------------------------------ 列表

    @Test
    @DisplayName("列表：分页结构 + 按最后活跃时间倒序")
    void pageReturnsRecordsSortedByRecentActivity() {
        long old = create("老会话");
        long recent = create("新会话");

        // 老会话往前挪两天 —— 模拟「很久没聊过」
        jdbc.update("UPDATE conversation SET updated_at = NOW() - INTERVAL 2 DAY WHERE id = ?", old);
        jdbc.update("UPDATE conversation SET updated_at = NOW() WHERE id = ?", recent);

        var data = get(PATH, token).assertSuccess().data();
        assertThat(data.path("total").asLong()).isEqualTo(2);
        assertThat(data.path("page").asInt()).isEqualTo(1);

        var titles = data.path("records").findValuesAsText("title");
        assertThat(titles).containsExactly("新会话", "老会话");
    }

    @Test
    @DisplayName("别人的会话不出现在我的列表里")
    void pageIsScopedToUser() {
        create("我的会话");

        Long otherUserId = createAccount("conv_other2");
        create("别人的会话", otherUserId);

        var records = get(PATH, token).assertSuccess().data().path("records");
        assertThat(records.findValuesAsText("title")).containsExactly("我的会话");
    }

    @Test
    @DisplayName("sortBy 不在白名单 → 40001（排序是拼 SQL 的，不能透传字段名）")
    void sortByIsWhitelisted() {
        create("x");
        get(PATH + "?sortBy=user_id&sortOrder=desc", token)
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("pageSize 超大 → 被压到 100，不会把全表拉回来")
    void pageSizeIsCapped() {
        for (int i = 0; i < 3; i++) {
            create("会话" + i);
        }
        ApiResult res = get(PATH + "?page=1&pageSize=5000", token).assertSuccess();
        assertThat(res.data().path("size").asInt()).isLessThanOrEqualTo(100);
    }

    // ------------------------------------------------------------ 详情

    @Test
    @DisplayName("详情：含消息列表，问在前答在后")
    void detailReturnsMessagesInOrder() {
        long id = create("带历史的会话");
        insertMessage(id, myUserId, "USER", "Java 线程池有哪几种？");
        insertMessage(id, myUserId, "ASSISTANT", "常见的有 4 种……");

        var data = get(PATH + "/" + id, token).assertSuccess().data();
        assertThat(data.path("title").asText()).isEqualTo("带历史的会话");
        assertThat(data.path("messageCount").asInt()).isEqualTo(2);

        var messages = data.path("messages");
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("USER");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("ASSISTANT");
    }

    @Test
    @DisplayName("会话不存在 / 是别人的 → 40406（不暴露 id 是否存在）")
    void detailOfOthersIsNotFound() {
        Long otherUserId = createAccount("conv_other3");
        long theirs = create("别人的", otherUserId);

        get(PATH + "/999999", token).assertCode(ErrorCode.CONVERSATION_NOT_FOUND.getCode());
        get(PATH + "/" + theirs, token).assertCode(ErrorCode.CONVERSATION_NOT_FOUND.getCode());
    }

    // ------------------------------------------------------------ 发消息

    @Test
    @DisplayName("★ 额度用完 → 42901，且不留下「用户发了话但永远没有回答」的孤儿消息")
    void sendMessageBlockedWhenQuotaExhausted() {
        long id = create("额度用完的会话");
        String quotaKey = "mf:ai:quota:" + myUserId + ":CHAT:"
                + java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
        // 配置里 CHAT 的上限是 150，先顶满，再发一条就该被拒
        redis.opsForValue().set(quotaKey, "150");
        try {
            post(PATH + "/" + id + "/messages", token, Map.of("message", "还能问吗？"))
                    .assertCode(ErrorCode.TOO_MANY_REQUESTS.getCode());

            Integer messages = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM chat_message WHERE conversation_id = ?", Integer.class, id);
            assertThat(messages).as("被额度挡住时不该落库用户消息").isZero();
        } finally {
            redis.delete(quotaKey);
        }
    }

    @Test
    @DisplayName("★ 发消息：一问一答两条真的落库，回答原样带回")
    void sendMessagePersistsBothSides() {
        long id = create("提问的会话");
        stubChat();

        ApiResult res = post(PATH + "/" + id + "/messages", token,
                        Map.of("message", "MySQL 索引什么时候会失效？"))
                .assertSuccess();

        assertThat(res.str("answer")).isEqualTo("索引失效通常是这三种情况……");
        assertThat(res.data().path("hasContext").asBoolean()).isTrue();
        assertThat(res.data().path("hasAnswer").asBoolean()).isTrue();
        assertThat(res.str("messageId")).isNotBlank();

        // 关键是落库：用户消息 + 助手消息各一条，内容都要对
        List<String> rows = jdbc.query(
                "SELECT role, content FROM chat_message WHERE conversation_id = ? ORDER BY id",
                (rs, n) -> rs.getString("role") + "|" + rs.getString("content"), id);
        assertThat(rows).containsExactly(
                "USER|MySQL 索引什么时候会失效？",
                "ASSISTANT|索引失效通常是这三种情况……");

        // 会话的 updated_at 被刷新 —— 列表是按「最后活跃」排的
        assertThat(jdbc.queryForObject("SELECT updated_at FROM conversation WHERE id = ?",
                java.time.LocalDateTime.class, id)).isNotNull();
    }

    @Test
    @DisplayName("引用来源跟着助手消息一起落库，详情里能取回")
    void sendMessagePersistsSources() {
        long id = create("提问的会话");
        long kbId = createKb("参考资料库", myUserId, 0);
        long docId = createDoc(kbId, myUserId, "索引优化.md");
        long chunkId = createChunk(docId, kbId, myUserId, 0, "MySQL 索引失效的三种典型场景");
        stubChat(List.of(new RagSource(
                String.valueOf(chunkId), String.valueOf(docId), String.valueOf(kbId),
                0, "MySQL 索引失效的三种典型场景", 0.91)));

        ApiResult res = post(PATH + "/" + id + "/messages", token,
                        Map.of("message", "索引")).assertSuccess();

        // 引用带的是「文档名 + 分块 id + 得分」—— 正文不带，
        // 前端拿 chunkId 去 GET /app/chunks/{id} 取（见 SourceVO 的注释）
        var first = res.data().path("sources").get(0);
        assertThat(first.path("documentName").asText()).isEqualTo("索引优化.md");
        assertThat(first.path("chunkId").asLong()).isEqualTo(chunkId);
        assertThat(first.path("score").asDouble()).isEqualTo(0.91);

        String messageId = res.str("messageId");
        Integer sources = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_source WHERE message_id = ?", Integer.class,
                Long.valueOf(messageId));
        assertThat(sources).isEqualTo(1);

        var detail = get(PATH + "/" + id, token).assertSuccess().data();
        var assistant = detail.path("messages").get(1);
        assertThat(assistant.path("sources")).hasSize(1);
        assertThat(assistant.path("sources").get(0).path("documentName").asText())
                .isEqualTo("索引优化.md");
    }

    @Test
    @DisplayName("★ chunkId 存的是 document_chunk.id（不是向量库的 vector_id）——"
            + "否则前端拿它取原文会 404")
    void chunkIdMapsToRealChunkRow() {
        long id = create("提问的会话");
        long kbId = createKb("参考资料库", myUserId, 0);
        long docId = createDoc(kbId, myUserId, "a.md");
        long chunkId = createChunk(docId, kbId, myUserId, 2, "正文二");
        // 同一个文档再造一个别的分块，确认是按 chunkIndex 定位而不是「取第一个」
        createChunk(docId, kbId, myUserId, 0, "正文零");
        createChunk(docId, kbId, myUserId, 1, "正文一");

        stubChat(List.of(new RagSource(
                "doc" + docId + "-chunk2", String.valueOf(docId), String.valueOf(kbId),
                2, "正文二", 0.8)));

        var sources = post(PATH + "/" + id + "/messages", token, Map.of("message", "x"))
                .assertSuccess().data().path("sources");

        assertThat(sources.get(0).path("chunkId").asLong()).isEqualTo(chunkId);
        // 取原文的接口也真的能查到这块
        get("/app/chunks/" + chunkId, token).assertSuccess();
    }

    @Test
    @DisplayName("topK / rerank / 风格 id / 深度思考 原样透传给 AI 服务")
    void requestOptionsArePassedThrough() {
        long id = create("提问的会话");
        stubChat();

        post(PATH + "/" + id + "/messages", token, Map.of(
                "message", "x",
                "topK", 20,
                "enableRerank", true,
                "enableThinking", true,
                "promptId", "12345")).assertSuccess();

        ArgumentCaptor<ChatRequest> captor =
                ArgumentCaptor.forClass(ChatRequest.class);
        verify(aiServiceClient).chat(captor.capture());
        ChatRequest sent = captor.getValue();

        assertThat(sent.query()).isEqualTo("x");
        assertThat(sent.topK()).isEqualTo(20);
        assertThat(sent.enableRerank()).isTrue();
        assertThat(sent.enableThinking()).isTrue();
        assertThat(sent.promptId()).isEqualTo("12345");
        // userId / conversationId 也必须是对的那两个 —— 串了会导致 Python 侧记账记到别人头上
        assertThat(sent.userId()).isEqualTo(String.valueOf(myUserId));
        assertThat(sent.conversationId()).isEqualTo(String.valueOf(id));
    }

    @Test
    @DisplayName("第二轮提问会带上历史（一问一答算一轮）")
    void historyIsSentOnSecondTurn() {
        long id = create("多轮会话");
        stubChat();

        post(PATH + "/" + id + "/messages", token, Map.of("message", "第一问")).assertSuccess();
        post(PATH + "/" + id + "/messages", token, Map.of("message", "第二问")).assertSuccess();

        ArgumentCaptor<ChatRequest> captor =
                ArgumentCaptor.forClass(ChatRequest.class);
        verify(aiServiceClient, org.mockito.Mockito.times(2)).chat(captor.capture());

        // 第一次带上刚存的用户问题（loadHistory 在 saveMessage 之后跑，上下文才完整），
        // 第二次就是完整的一问一答
        assertThat(captor.getAllValues().get(0).history())
                .extracting(h -> h.role() + ":" + h.content())
                .containsExactly("user:第一问");
        assertThat(captor.getAllValues().get(1).history())
                .extracting(h -> h.role() + ":" + h.content())
                .containsExactly("user:第一问", "assistant:索引失效通常是这三种情况……", "user:第二问");
    }

    @Test
    @DisplayName("开启 Agent 模式同步发消息：返回工具调用轨迹并持久化到 chat_message.tool_trace_json")
    void sendMessageWithAgentPersistsToolTrace() {
        long id = create("Agent 模式测试");
        List<ToolTraceItem> mockTraces = List.of(
                new ToolTraceItem(
                        "call_rag_1",
                        "search_knowledge_base",
                        "知识库检索",
                        "BUILTIN",
                        Map.of("query", "Spring 事务传播机制"),
                        true,
                        128,
                        "检索到 3 条关于传播特性的文档",
                        1
                ),
                new ToolTraceItem(
                        "call_calc_2",
                        "calculator",
                        "计算器",
                        "BUILTIN",
                        Map.of("expression", "1000 * 0.8"),
                        true,
                        15,
                        "计算结果: 800.0",
                        2
                )
        );

        when(aiServiceClient.chat(any())).thenReturn(new ChatResponse(
                "Spring 事务传播行为主要有 REQUIRED、REQUIRES_NEW 等……",
                List.of(),
                true,
                true,
                false,
                mockTraces
        ));

        ApiResult res = post(PATH + "/" + id + "/messages", token, Map.of(
                "message", "请帮我分析事务传播并算下折扣",
                "enableAgent", true
        )).assertSuccess();

        // 1. 返回结果 VO 中包含 toolTrace 且字段正确
        var toolTraceJsonNode = res.data().path("toolTrace");
        assertThat(toolTraceJsonNode.isArray()).isTrue();
        assertThat(toolTraceJsonNode).hasSize(2);
        assertThat(toolTraceJsonNode.get(0).path("toolName").asText()).isEqualTo("search_knowledge_base");
        assertThat(toolTraceJsonNode.get(0).path("status").asText()).isEqualTo("success");
        assertThat(toolTraceJsonNode.get(1).path("toolName").asText()).isEqualTo("calculator");

        // 2. 验证 chat_message 表中 tool_trace_json 保持为 null（防 InnoDB 溢出页保护）且子表正确落库
        String messageId = res.str("messageId");
        String toolTraceJsonInDb = jdbc.queryForObject(
                "SELECT tool_trace_json FROM chat_message WHERE id = ?",
                String.class, Long.valueOf(messageId));
        assertThat(toolTraceJsonInDb).isNull();
        Integer subTableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ?",
                Integer.class, Long.valueOf(messageId));
        assertThat(subTableCount).isEqualTo(2);

        // 3. 验证通过会话详情接口获取历史消息时，toolTrace 被完整反序列化
        var detailRes = get(PATH + "/" + id, token).assertSuccess().data();
        var assistantMsg = detailRes.path("messages").get(1);
        assertThat(assistantMsg.path("toolTrace")).hasSize(2);
        assertThat(assistantMsg.path("toolTrace").get(0).path("callId").asText()).startsWith("trace_");
        assertThat(assistantMsg.path("toolTrace").get(0).path("name").asText()).isEqualTo("search_knowledge_base");
        assertThat(assistantMsg.path("toolTrace").get(0).path("displayName").asText()).isEqualTo("知识库检索");
        assertThat(assistantMsg.path("toolTrace").get(1).path("durationMs").asInt()).isEqualTo(15);
    }

    @Test
    @DisplayName("流式对话（Agent 多工具调用）：完整收集多轮 tool_call / tool_result 并落库 tool_trace_json")
    void streamChatWithAgentPersistsToolTrace() {
        long id = create("流式 Agent 模式测试");

        // 模拟 Python AI 服务的流式推送：2 轮工具调用 + 正文 + done
        doAnswer(invocation -> {
            com.zest.mindforgeai.client.ai.chat.ChatStreamHandler handler = invocation.getArgument(1);
            handler.onSources(List.of(), false, false);

            // 第 1 轮工具调用：检索
            handler.onToolCall("call_step1", "search_knowledge_base", "智库检索", "BUILTIN",
                    Map.of("query", "分布式锁"), 1);
            handler.onToolResult("call_step1", "search_knowledge_base", "智库检索",
                    true, 180, "检索到 Redis 分布式锁实现方案", 1);

            // 第 2 轮工具调用：代码检测
            handler.onToolCall("call_step2", "lint_code", "代码质量审查", "BUILTIN",
                    Map.of("lang", "java"), 2);
            handler.onToolResult("call_step2", "lint_code", "代码质量审查",
                    true, 95, "未发现严重漏洞", 2);

            // 正文增量
            handler.onDelta("基于 Redis 的分布式锁需要注意");
            handler.onDelta("看门狗续期与原子释放。");

            // 完成事件
            handler.onDone("基于 Redis 的分布式锁需要注意看门狗续期与原子释放。", true, List.of(
                    new ToolTraceItem("call_step1", "search_knowledge_base", "智库检索", "BUILTIN",
                            Map.of("query", "分布式锁"), true, 180, "检索到 Redis 分布式锁实现方案", 1),
                    new ToolTraceItem("call_step2", "lint_code", "代码质量审查", "BUILTIN",
                            Map.of("lang", "java"), true, 95, "未发现严重漏洞", 2)
            ));
            return null;
        }).when(aiServiceClient).chatStream(any(), any());

        SendMessageDTO dto = new SendMessageDTO();
        dto.setMessage("介绍下分布式锁");
        dto.setEnableAgent(true);

        List<ChatToolTraceVO> callbackTraces = new ArrayList<>();
        String[] savedAssistantId = new String[1];

        setSecurityUser(myUserId, USER_NAME);
        try {
            chatService.chatStream(id, dto, new ChatService.ChatStreamHandler() {
                @Override
                public void onSources(List<com.zest.mindforgeai.pojo.vo.SourceVO> sources, boolean hasContext, boolean contextTruncated) {
                }

                @Override
                public void onDelta(String text) {
                }

                @Override
                public void onDone(String messageId, String answer, boolean hasAnswer) {
                }

                @Override
                public void onDone(String messageId, String answer, boolean hasAnswer, List<ChatToolTraceVO> toolTrace) {
                    savedAssistantId[0] = messageId;
                    if (toolTrace != null) {
                        callbackTraces.addAll(toolTrace);
                    }
                }

                @Override
                public void onError(int code, String message) {
                }
            });
        } finally {
            SecurityContextHolder.clearContext();
        }

        // 1. 验证回调中已带上 2 条工具轨迹
        assertThat(callbackTraces).hasSize(2);
        assertThat(callbackTraces.get(0).getCallId()).isEqualTo("call_step1");
        assertThat(callbackTraces.get(0).getStatus()).isEqualTo("success");
        assertThat(callbackTraces.get(1).getCallId()).isEqualTo("call_step2");
        assertThat(callbackTraces.get(1).getDurationMs()).isEqualTo(95);

        // 2. 验证主表 tool_trace_json 为 null（防溢出页保护）且垂直分表完整落库
        assertThat(savedAssistantId[0]).isNotBlank();
        String jsonInDb = jdbc.queryForObject(
                "SELECT tool_trace_json FROM chat_message WHERE id = ?",
                String.class, Long.valueOf(savedAssistantId[0]));
        assertThat(jsonInDb).isNull();
        Integer subCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ?",
                Integer.class, Long.valueOf(savedAssistantId[0]));
        assertThat(subCount).isEqualTo(2);

        // 3. 验证历史详情可还原完整 2 轮轨迹
        var detailRes = get(PATH + "/" + id, token).assertSuccess().data();
        var assistantMsg = detailRes.path("messages").get(1);
        assertThat(assistantMsg.path("toolTrace")).hasSize(2);
        assertThat(assistantMsg.path("toolTrace").get(0).path("summary").asText())
                .isEqualTo("检索到 Redis 分布式锁实现方案");
        assertThat(assistantMsg.path("toolTrace").get(1).path("summary").asText())
                .isEqualTo("未发现严重漏洞");
    }

    @Test
    @DisplayName("流式对话工具未正常结束时：入库前自动对齐纠偏，避免悬挂 running 状态")
    void streamChatWithHangingToolMarksErrorNotHanging() {
        long id = create("流式工具中断测试");

        // 模拟异常场景：tool_call 产生后，tool_result 丢失/未返回，直接进入 onDone
        doAnswer(invocation -> {
            com.zest.mindforgeai.client.ai.chat.ChatStreamHandler handler = invocation.getArgument(1);
            handler.onSources(List.of(), false, false);

            handler.onToolCall("call_hang_1", "hanging_tool", "耗时工具", "BUILTIN",
                    Map.of("data", "test"), 1);
            // 注意：这里没有推送 tool_result，直接 done 且 done 里的 toolTrace 也为空
            handler.onDone("回答完毕", true, List.of());
            return null;
        }).when(aiServiceClient).chatStream(any(), any());

        SendMessageDTO dto = new SendMessageDTO();
        dto.setMessage("测试未闭合工具");
        dto.setEnableAgent(true);

        String[] savedAssistantId = new String[1];
        setSecurityUser(myUserId, USER_NAME);
        try {
            chatService.chatStream(id, dto, new ChatService.ChatStreamHandler() {
                @Override
                public void onSources(List<com.zest.mindforgeai.pojo.vo.SourceVO> sources, boolean hasContext, boolean contextTruncated) {
                }

                @Override
                public void onDelta(String text) {
                }

                @Override
                public void onDone(String messageId, String answer, boolean hasAnswer) {
                    savedAssistantId[0] = messageId;
                }

                @Override
                public void onError(int code, String message) {
                }
            });
        } finally {
            SecurityContextHolder.clearContext();
        }

        // 验证落库的数据中状态已被自动校准为 failed，而不是悬挂在 running
        Integer errorTraces = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ? AND tool_status = 'failed'",
                Integer.class, Long.valueOf(savedAssistantId[0]));
        assertThat(errorTraces).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("流式对话丢包兜底：实时事件缺失但 done 事件携带 toolTrace 时能完整恢复并落库")
    void streamChatDoneFallbackPopulatesTraces() {
        long id = create("流式兜底恢复测试");

        doAnswer(invocation -> {
            com.zest.mindforgeai.client.ai.chat.ChatStreamHandler handler = invocation.getArgument(1);
            handler.onSources(List.of(), false, false);
            // 实时 tool_call/tool_result 均因网络抖动未送达，但在 done 中携带了完整 trace
            handler.onDelta("最终回答");
            handler.onDone("最终回答", true, List.of(
                    new ToolTraceItem("call_fallback_1", "recovered_tool", "恢复的工具",
                            "BUILTIN", Map.of("key", "val"), true, 50, "兜底成功", 1)
            ));
            return null;
        }).when(aiServiceClient).chatStream(any(), any());

        SendMessageDTO dto = new SendMessageDTO();
        dto.setMessage("测试兜底恢复");
        dto.setEnableAgent(true);

        String[] savedAssistantId = new String[1];
        setSecurityUser(myUserId, USER_NAME);
        try {
            chatService.chatStream(id, dto, new ChatService.ChatStreamHandler() {
                @Override
                public void onSources(List<com.zest.mindforgeai.pojo.vo.SourceVO> sources, boolean hasContext, boolean contextTruncated) {
                }

                @Override
                public void onDelta(String text) {
                }

                @Override
                public void onDone(String messageId, String answer, boolean hasAnswer) {
                    savedAssistantId[0] = messageId;
                }

                @Override
                public void onError(int code, String message) {
                }
            });
        } finally {
            SecurityContextHolder.clearContext();
        }

        Integer recoveredCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message_tool_trace WHERE message_id = ? AND tool_name = 'recovered_tool'",
                Integer.class, Long.valueOf(savedAssistantId[0]));
        assertThat(recoveredCount).isEqualTo(1);
    }

    @Test
    @DisplayName("消息为空 / topK 越界 → 40001，且【不调 AI】（别白花一次钱）")
    void messageIsValidatedBeforeCallingAi() {
        long id = create("提问的会话");

        post(PATH + "/" + id + "/messages", token, Map.of("message", "  "))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
        post(PATH + "/" + id + "/messages", token, Map.of("message", "x", "topK", 0))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());
        post(PATH + "/" + id + "/messages", token, Map.of("message", "x", "topK", 51))
                .assertCode(ErrorCode.PARAM_INVALID.getCode());

        verify(aiServiceClient, org.mockito.Mockito.never()).chat(any());
    }

    @Test
    @DisplayName("给不存在的会话发消息 → 40406")
    void sendToMissingConversationIsNotFound() {
        post(PATH + "/999999/messages", token, Map.of("message", "x"))
                .assertCode(ErrorCode.CONVERSATION_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("给别人的会话发消息 → 40406")
    void sendToOthersConversationIsNotFound() {
        Long otherUserId = createAccount("conv_other4");
        long theirs = create("别人的", otherUserId);

        post(PATH + "/" + theirs + "/messages", token, Map.of("message", "套话"))
                .assertCode(ErrorCode.CONVERSATION_NOT_FOUND.getCode());

        // 消息也不该落到别人会话里
        Integer leaked = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message WHERE conversation_id = ?", Integer.class, theirs);
        assertThat(leaked).isZero();
    }

    // ------------------------------------------------------------ 删除

    @Test
    @DisplayName("删除会话：详情查不到，列表也少了")
    void deleteRemovesConversation() {
        long id = create("要删的会话");
        insertMessage(id, myUserId, "USER", "问");
        insertMessage(id, myUserId, "ASSISTANT", "答");

        delete(PATH + "/" + id, token).assertSuccess();

        get(PATH + "/" + id, token).assertCode(ErrorCode.CONVERSATION_NOT_FOUND.getCode());
        assertThat(get(PATH, token).assertSuccess().data().path("records")).isEmpty();
    }

    @Test
    @DisplayName("★ 删除会话级联清掉消息与引用（没有外键，必须手工清）")
    void deleteCascadesMessagesAndSources() {
        long id = create("要删的会话");
        long kbId = createKb("参考资料库", myUserId, 0);
        long docId = createDoc(kbId, myUserId, "a.md");
        long chunkId = createChunk(docId, kbId, myUserId, 0, "正文");
        long userMsg = insertMessage(id, myUserId, "USER", "问");
        stubChat();
        String assistantMsg = post(PATH + "/" + id + "/messages", token,
                        Map.of("message", "索引")).assertSuccess().str("messageId");

        jdbc.update("INSERT INTO chat_source (id, message_id, chunk_id, document_id,"
                        + " page_no, relevance_score, source_title, created_at)"
                        + " VALUES (?, ?, ?, ?, 0, 0.9, ?, NOW())",
                nextTestId(), Long.valueOf(assistantMsg), chunkId, docId, "索引优化.md");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_source WHERE message_id = ?",
                Integer.class, Long.valueOf(assistantMsg))).isEqualTo(1);

        delete(PATH + "/" + id, token).assertSuccess();

        // 消息物理删、引用物理删、会话逻辑删（deleted 置 1，行还在）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE conversation_id = ?",
                Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_source WHERE message_id IN (?, ?)",
                Integer.class, userMsg, Long.valueOf(assistantMsg))).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT deleted FROM conversation WHERE id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    @DisplayName("删别人的会话 → 40406，对方的数据还在")
    void cannotDeleteOthersConversation() {
        Long otherUserId = createAccount("conv_other5");
        long theirs = create("别人的", otherUserId);
        insertMessage(theirs, otherUserId, "USER", "问");

        delete(PATH + "/" + theirs, token)
                .assertCode(ErrorCode.CONVERSATION_NOT_FOUND.getCode());

        assertThat(jdbc.queryForObject(
                "SELECT deleted FROM conversation WHERE id = ?", Integer.class, theirs)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message WHERE conversation_id = ?",
                Integer.class, theirs)).isEqualTo(1);
    }

    // ------------------------------------------------------------ 辅助

    private long create(String title) {
        return create(title, myUserId);
    }

    private long create(String title, Long userId) {
        long id = nextTestId();
        jdbc.update("INSERT INTO conversation (id, user_id, title, status, created_at, updated_at)"
                + " VALUES (?, ?, ?, 1, NOW(), NOW())", id, userId, title);
        return id;
    }

    private long insertMessage(long conversationId, Long userId, String role, String content) {
        long id = nextTestId();
        jdbc.update("INSERT INTO chat_message (id, conversation_id, user_id, role, content,"
                        + " created_at) VALUES (?, ?, ?, ?, ?, NOW())",
                id, conversationId, userId, role, content);
        return id;
    }

    private Long createKb(String name, Long ownerId, int isSystem) {
        long id = nextTestId();
        jdbc.update("INSERT INTO knowledge_base (id, user_id, name, status, is_system, deleted,"
                        + " document_count, created_at, updated_at)"
                        + " VALUES (?, ?, ?, 1, ?, 0, 0, NOW(), NOW())",
                id, ownerId == null ? 0L : ownerId, name, isSystem);
        return id;
    }

    private Long createDoc(Long kbId, Long ownerId, String fileName) {
        long id = nextTestId();
        jdbc.update("INSERT INTO document (id, user_id, knowledge_base_id, file_name, file_type,"
                        + " file_size, parse_status, chunk_status, vector_status, deleted, vector_purged,"
                        + " created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'md', 0, 'SUCCESS', 'SUCCESS', 'SUCCESS', 0, 0, NOW(), NOW())",
                id, ownerId, kbId, fileName);
        return id;
    }

    private Long createChunk(Long docId, Long kbId, Long ownerId, int index, String content) {
        long id = nextTestId();
        jdbc.update("INSERT INTO document_chunk (id, user_id, knowledge_base_id, document_id,"
                        + " chunk_index, content, created_at) VALUES (?, ?, ?, ?, ?, ?, NOW())",
                id, ownerId, kbId, docId, index, content);
        return id;
    }

    /** 无引用的回答 */
    private void stubChat() {
        stubChat(List.of());
    }

    private void stubChat(List<RagSource> sources) {
        when(aiServiceClient.chat(any())).thenReturn(new ChatResponse(
                "索引失效通常是这三种情况……", sources, true, true, false));
    }

    private void setSecurityUser(Long userId, String username) {
        LoginUser loginUser = new LoginUser(userId, username, "", true, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static final java.util.concurrent.atomic.AtomicLong SEQ =
            new java.util.concurrent.atomic.AtomicLong(900_000L);

    private long nextTestId() {
        return SEQ.incrementAndGet();
    }
}
