package com.zest.mindforgeai.service.support;

import com.zest.mindforgeai.pojo.vo.AsyncTaskEventVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 异步长任务 SSE 事件广播器。
 * <p>
 * 管理任务与客户端 SseEmitter 的订阅关系，支持进度实时推演事件推送与防断链心跳保活。
 *
 * @author crx
 * @since 2026-11-20
 */
@Slf4j
@Component
public class AsyncTaskBroadcaster {

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> taskEmitters = new ConcurrentHashMap<>();

    /**
     * 注册客户端 SSE 监听。
     */
    public void register(String taskId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = taskEmitters.computeIfAbsent(taskId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        emitter.onCompletion(() -> removeEmitter(taskId, emitter));
        emitter.onTimeout(() -> removeEmitter(taskId, emitter));
        emitter.onError(e -> removeEmitter(taskId, emitter));
    }

    /**
     * 向该任务的所有订阅者广播推演事件。
     */
    public void broadcast(String taskId, AsyncTaskEventVO event) {
        List<SseEmitter> emitters = taskEmitters.get(taskId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("task_event")
                        .data(event, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                log.debug("[method=broadcast] SSE 推送异常，移除断开连接 taskId={}", taskId);
                removeEmitter(taskId, emitter);
            }
        }
    }

    /**
     * 任务完成或失败时关闭并清理所有 SSE 监听器。
     */
    public void complete(String taskId) {
        List<SseEmitter> emitters = taskEmitters.remove(taskId);
        if (emitters != null) {
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 定时发送 SSE 协议保活心跳包，防止代理中间件（Nginx/网关）在长任务等待时超时断开连接。
     */
    @Scheduled(fixedDelay = 15000)
    public void sendHeartbeat() {
        if (taskEmitters.isEmpty()) {
            return;
        }
        for (Map.Entry<String, CopyOnWriteArrayList<SseEmitter>> entry : taskEmitters.entrySet()) {
            String taskId = entry.getKey();
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (Exception e) {
                    removeEmitter(taskId, emitter);
                }
            }
        }
    }

    private void removeEmitter(String taskId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = taskEmitters.get(taskId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                taskEmitters.remove(taskId, list);
            }
        }
    }
}
