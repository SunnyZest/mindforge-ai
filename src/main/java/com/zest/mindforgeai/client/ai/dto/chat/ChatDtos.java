package com.zest.mindforgeai.client.ai.dto.chat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * Chat / RAG 域与 Python AI 服务的线上契约。
 * 字段名与 Python 侧 camelCase 对齐，不直接暴露给前端。
 */
public final class ChatDtos {

    private ChatDtos() {
    }

    public record HistoryItem(String role, String content) {
    }

    public record ChatRequest(String userId,
                              String knowledgeBaseId,
                              String conversationId,
                              String query,
                              Integer topK,
                              Boolean enableRerank,
                              /** 可空 = 使用管理员配置的默认风格。 */
                              String promptId,
                              List<HistoryItem> history,
                              Boolean enableAgent) {
        public ChatRequest(String userId,
                           String knowledgeBaseId,
                           String conversationId,
                           String query,
                           Integer topK,
                           Boolean enableRerank,
                           String promptId,
                           List<HistoryItem> history) {
            this(userId, knowledgeBaseId, conversationId, query, topK, enableRerank, promptId, history, false);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatData(String answer,
                           List<Source> sources,
                           Boolean hasContext,
                           /** false = 模型判断资料不足，返回的是兜底话术。 */
                           Boolean hasAnswer,
                           Boolean contextTruncated,
                           List<ToolTraceItem> toolTrace) {
        public ChatData(String answer,
                        List<Source> sources,
                        Boolean hasContext,
                        Boolean hasAnswer,
                        Boolean contextTruncated) {
            this(answer, sources, hasContext, hasAnswer, contextTruncated, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolTraceItem(String callId,
                                String toolName,
                                String displayName,
                                String toolType,
                                Map<String, Object> arguments,
                                Boolean success,
                                Integer durationMs,
                                String summary,
                                Integer step) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Source(String chunkId,
                         String documentId,
                         String knowledgeBaseId,
                         Integer chunkIndex,
                         String content,
                         Double score) {
    }

    public record SearchRequest(String userId,
                                String knowledgeBaseId,
                                String query,
                                Integer topK,
                                Boolean enableRerank) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SearchData(List<Source> results, Integer total, Boolean reranked) {
    }

    /**
     * 流式事件回调：sources → tool_call/tool_result → delta → done/error。
     * onError 代替 onDone，不会同时出现。
     */
    public interface ChatStreamHandler {

        void onSources(List<Source> sources, boolean hasContext, boolean contextTruncated);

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
}