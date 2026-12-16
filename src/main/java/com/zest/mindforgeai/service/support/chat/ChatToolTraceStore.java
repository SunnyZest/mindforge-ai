package com.zest.mindforgeai.service.support.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.ai.chat.dto.ToolTraceItem;
import com.zest.mindforgeai.mapper.ChatMessageToolTraceMapper;
import com.zest.mindforgeai.pojo.entity.ChatMessageToolTrace;
import com.zest.mindforgeai.pojo.vo.ChatToolTraceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Agent 工具调用轨迹：AI DTO → VO、实时事件与 done 兜底轨迹合并、垂直分表落库。
 */
@Slf4j
@Component
public class ChatToolTraceStore {

    private final ChatMessageToolTraceMapper toolTraceMapper;
    private final ObjectMapper objectMapper;

    public ChatToolTraceStore(ChatMessageToolTraceMapper toolTraceMapper,
                              ObjectMapper objectMapper) {
        this.toolTraceMapper = toolTraceMapper;
        this.objectMapper = objectMapper;
    }

    public List<ChatToolTraceVO> toVOs(List<ToolTraceItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<ChatToolTraceVO> list = new ArrayList<>(items.size());
        for (ToolTraceItem item : items) {
            list.add(new ChatToolTraceVO()
                    .setCallId(StringUtils.hasText(item.callId()) ? item.callId() : ("call_" + (list.size() + 1)))
                    .setToolName(item.toolName())
                    .setDisplayName(StringUtils.hasText(item.displayName()) ? item.displayName() : item.toolName())
                    .setToolType(StringUtils.hasText(item.toolType()) ? item.toolType() : "BUILTIN")
                    .setArguments(item.arguments() != null ? item.arguments() : Map.of())
                    .setStep(Objects.requireNonNullElse(item.step(), 1))
                    .setStatus(Boolean.FALSE.equals(item.success()) ? "error" : "success")
                    .setDurationMs(item.durationMs())
                    .setSummary(item.summary()));
        }
        return list;
    }

    /** 实时事件没有完整结果时，以 done 携带的完整轨迹兜底/补齐。 */
    public void mergeDone(List<ChatToolTraceVO> collected, List<ToolTraceItem> doneTraces) {
        if (doneTraces == null || doneTraces.isEmpty()) {
            return;
        }
        Map<String, ChatToolTraceVO> existingMap = new HashMap<>();
        for (ChatToolTraceVO trace : collected) {
            if (StringUtils.hasText(trace.getCallId())) {
                existingMap.put(trace.getCallId(), trace);
            }
        }
        for (ToolTraceItem item : doneTraces) {
            String callId = item.callId();
            if (StringUtils.hasText(callId) && existingMap.containsKey(callId)) {
                ChatToolTraceVO trace = existingMap.get(callId);
                if ("running".equalsIgnoreCase(trace.getStatus())) {
                    trace.setStatus(Boolean.FALSE.equals(item.success()) ? "error" : "success");
                }
                if (trace.getDurationMs() == null || trace.getDurationMs() == 0) {
                    trace.setDurationMs(item.durationMs());
                }
                if (!StringUtils.hasText(trace.getSummary())) {
                    trace.setSummary(item.summary());
                }
                if (trace.getArguments() == null || trace.getArguments().isEmpty()) {
                    trace.setArguments(item.arguments() != null ? item.arguments() : Map.of());
                }
            } else {
                collected.add(new ChatToolTraceVO()
                        .setCallId(StringUtils.hasText(item.callId()) ? item.callId() : ("call_" + (collected.size() + 1)))
                        .setToolName(item.toolName())
                        .setDisplayName(StringUtils.hasText(item.displayName()) ? item.displayName() : item.toolName())
                        .setToolType(StringUtils.hasText(item.toolType()) ? item.toolType() : "BUILTIN")
                        .setArguments(item.arguments() != null ? item.arguments() : Map.of())
                        .setStep(Objects.requireNonNullElse(item.step(), 1))
                        .setStatus(Boolean.FALSE.equals(item.success()) ? "error" : "success")
                        .setDurationMs(item.durationMs())
                        .setSummary(item.summary()));
            }
        }
    }

    /** 流中断时把仍在 running 的轨迹收尾，避免历史回放卡在加载态。 */
    public void closeDangling(List<ChatToolTraceVO> traces) {
        for (ChatToolTraceVO trace : traces) {
            if ("running".equalsIgnoreCase(trace.getStatus())) {
                trace.setStatus("error").setSummary("执行中断未返回结果");
            }
        }
    }

    public void save(Long messageId, List<ChatToolTraceVO> traces) {
        if (messageId == null || traces == null || traces.isEmpty()) {
            return;
        }
        int order = 1;
        for (ChatToolTraceVO trace : traces) {
            ChatMessageToolTrace entity = new ChatMessageToolTrace();
            entity.setMessageId(messageId);
            String toolName = StringUtils.hasText(trace.getToolName()) ? trace.getToolName() : trace.getName();
            entity.setToolName(truncate(toolName != null ? toolName : "unknown_tool", 64));
            entity.setDisplayName(truncate(trace.getDisplayName(), 64));
            String status = trace.getStatus();
            if ("error".equalsIgnoreCase(status)) {
                status = "failed";
            } else if (!StringUtils.hasText(status)) {
                status = "success";
            }
            entity.setToolStatus(truncate(status, 20));

            String inputStr = trace.getInput();
            if (!StringUtils.hasText(inputStr) && trace.getArguments() != null && !trace.getArguments().isEmpty()) {
                try {
                    inputStr = objectMapper.writeValueAsString(trace.getArguments());
                } catch (Exception ignore) {
                    inputStr = String.valueOf(trace.getArguments());
                }
            }
            entity.setInputSummary(truncate(inputStr, 200));

            String outputStr = StringUtils.hasText(trace.getOutputSummary()) ? trace.getOutputSummary() : trace.getSummary();
            entity.setOutputSummary(truncate(outputStr, 300));

            entity.setCostMs(trace.getCostMs() != null ? trace.getCostMs() : (trace.getDurationMs() != null ? trace.getDurationMs() : 0));
            entity.setStepOrder(trace.getStep() != null ? trace.getStep() : order);
            entity.setCreatedAt(LocalDateTime.now());
            toolTraceMapper.insert(entity);
            order++;
        }
    }

    private String truncate(String text, int maxLength) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}