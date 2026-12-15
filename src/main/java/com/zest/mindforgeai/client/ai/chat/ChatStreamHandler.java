package com.zest.mindforgeai.client.ai.chat;

import com.zest.mindforgeai.client.ai.chat.dto.RagSource;
import com.zest.mindforgeai.client.ai.chat.dto.ToolTraceItem;

import java.util.List;
import java.util.Map;

/**
 * AI 服务返回的流式事件：sources → tool_call/tool_result → delta → done/error。
 * onError 代替 onDone，不会同时出现。
 */
public interface ChatStreamHandler {

    void onSources(List<RagSource> sources, boolean hasContext, boolean contextTruncated);

    default void onToolCall(String callId, String toolName, String displayName,
                            String toolType, Map<String, Object> arguments, Integer step) {
    }

    default void onToolResult(String callId, String toolName, String displayName,
                              boolean success, int durationMs, String summary, Integer step) {
    }

    void onDelta(String text);

    void onDone(String answer, boolean hasAnswer);

    default void onDone(String answer, boolean hasAnswer, List<ToolTraceItem> toolTrace) {
        onDone(answer, hasAnswer);
    }

    void onError(int code, String message);
}