package com.zest.mindforgeai.service.support.chat;

import com.zest.mindforgeai.client.ai.chat.ChatStreamHandler;
import com.zest.mindforgeai.client.ai.chat.dto.RagSource;
import com.zest.mindforgeai.client.ai.chat.dto.ToolTraceItem;
import com.zest.mindforgeai.common.constant.ChatConstants;
import com.zest.mindforgeai.pojo.vo.ChatToolTraceVO;
import com.zest.mindforgeai.pojo.vo.SourceVO;
import com.zest.mindforgeai.service.ChatService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 流式对话事件桥：累积 AI 事件、实时转发给前端，done 时统一落库。
 * <p>
 * 每次流创建一个实例 —— 有可变状态，不能做成单例 Bean。
 */
@Slf4j
public class ChatStreamBridge implements ChatStreamHandler {

    private final Long conversationId;
    private final Long userId;
    private final String modelName;
    private final ChatService.ChatStreamHandler handler;
    private final ChatMessageStore messageStore;
    private final ChatToolTraceStore toolTraceStore;
    private final RagSourceResolver sourceResolver;

    private final List<RagSource> collected = new ArrayList<>();
    private final List<ChatToolTraceVO> collectedTraces = new ArrayList<>();
    private final Map<String, ChatToolTraceVO> traceByCallId = new HashMap<>();
    private final StringBuilder streamed = new StringBuilder();

    public ChatStreamBridge(Long conversationId,
                            Long userId,
                            String modelName,
                            ChatService.ChatStreamHandler handler,
                            ChatMessageStore messageStore,
                            ChatToolTraceStore toolTraceStore,
                            RagSourceResolver sourceResolver) {
        this.conversationId = conversationId;
        this.userId = userId;
        this.modelName = modelName;
        this.handler = handler;
        this.messageStore = messageStore;
        this.toolTraceStore = toolTraceStore;
        this.sourceResolver = sourceResolver;
    }

    @Override
    public void onSources(List<RagSource> sources,
                          boolean hasContext, boolean contextTruncated) {
        collected.clear();
        if (sources != null) {
            collected.addAll(sources);
        }
        handler.onSources(sourceResolver.toSourceVOs(sources), hasContext, contextTruncated);
    }

    @Override
    public void onToolCall(String callId, String toolName, String displayName,
                           String toolType, Map<String, Object> arguments, Integer step) {
        String safeCallId = StringUtils.hasText(callId) ? callId.trim() : ("call_" + (collectedTraces.size() + 1));
        ChatToolTraceVO trace = new ChatToolTraceVO()
                .setCallId(safeCallId)
                .setToolName(toolName)
                .setDisplayName(StringUtils.hasText(displayName) ? displayName : toolName)
                .setToolType(StringUtils.hasText(toolType) ? toolType : "BUILTIN")
                .setArguments(arguments != null ? arguments : Map.of())
                .setStep(Objects.requireNonNullElse(step, 1))
                .setStatus("running");
        collectedTraces.add(trace);
        traceByCallId.put(safeCallId, trace);
        handler.onToolCall(safeCallId, toolName, displayName, toolType, arguments, step);
    }

    @Override
    public void onToolResult(String callId, String toolName, String displayName,
                             boolean success, int durationMs, String summary, Integer step) {
        String trimmedCallId = StringUtils.hasText(callId) ? callId.trim() : null;
        ChatToolTraceVO trace = trimmedCallId != null ? traceByCallId.get(trimmedCallId) : null;
        if (trace == null && !collectedTraces.isEmpty()) {
            for (int i = collectedTraces.size() - 1; i >= 0; i--) {
                ChatToolTraceVO candidate = collectedTraces.get(i);
                if (Objects.equals(candidate.getToolName(), toolName) && "running".equalsIgnoreCase(candidate.getStatus())) {
                    trace = candidate;
                    break;
                }
            }
        }
        if (trace == null) {
            String safeCallId = trimmedCallId != null ? trimmedCallId : ("call_" + (collectedTraces.size() + 1));
            trace = new ChatToolTraceVO()
                    .setCallId(safeCallId)
                    .setToolName(toolName)
                    .setDisplayName(StringUtils.hasText(displayName) ? displayName : toolName)
                    .setToolType("BUILTIN")
                    .setArguments(Map.of())
                    .setStep(Objects.requireNonNullElse(step, 1));
            collectedTraces.add(trace);
            traceByCallId.put(safeCallId, trace);
        }
        trace.setStatus(success ? "success" : "error")
                .setDurationMs(durationMs)
                .setSummary(summary);
        handler.onToolResult(trace.getCallId(), toolName, displayName, success, durationMs, summary, step);
    }

    @Override
    public void onDelta(String text) {
        streamed.append(text);
        handler.onDelta(text);
    }

    @Override
    public void onDone(String fullAnswer, boolean hasAnswer) {
        onDone(fullAnswer, hasAnswer, List.of());
    }

    @Override
    public void onDone(String fullAnswer, boolean hasAnswer, List<ToolTraceItem> doneTraces) {
        String answer = fullAnswer != null ? fullAnswer : streamed.toString();

        // 双保险：若 stream 过程中未收到实时 tool_call/tool_result 事件，以 done 携带的完整轨迹兜底
        if (collectedTraces.isEmpty()) {
            collectedTraces.addAll(toolTraceStore.toVOs(doneTraces));
        } else {
            toolTraceStore.mergeDone(collectedTraces, doneTraces);
        }
        toolTraceStore.closeDangling(collectedTraces);

        Long assistantId = messageStore.save(conversationId, userId,
                ChatConstants.ROLE_ASSISTANT, answer, modelName);
        toolTraceStore.save(assistantId, collectedTraces);
        List<SourceVO> sources = sourceResolver.saveSources(assistantId, collected);
        messageStore.touch(conversationId);

        log.info("[method=chatStream] 流式对话完成 conversationId={} 回答 {} 字，引用 {} 条，工具轨迹 {} 条",
                conversationId, answer.length(), sources.size(), collectedTraces.size());

        handler.onDone(String.valueOf(assistantId), answer, hasAnswer, collectedTraces);
    }

    @Override
    public void onError(int code, String message) {
        log.warn("[method=chatStream] 流式对话出错 conversationId={} code={} message={}（已输出 {} 字，未落库）",
                conversationId, code, message, streamed.length());
        handler.onError(code, message);
    }
}