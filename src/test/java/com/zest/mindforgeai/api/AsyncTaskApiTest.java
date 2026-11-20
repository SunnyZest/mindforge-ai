package com.zest.mindforgeai.api;

import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.AsyncTaskStatus;
import com.zest.mindforgeai.common.constant.AsyncTaskType;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.pojo.dto.TaskSubmitDTO;
import com.zest.mindforgeai.support.AbstractApiTest;
import com.zest.mindforgeai.support.ApiResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 全局异步慢任务接口端到端集成测试。
 *
 * @author crx
 * @since 2026-11-20
 */
@DisplayName("全局异步长任务中心接口")
class AsyncTaskApiTest extends AbstractApiTest {

    private static final String SAMPLE_RESUME = """
            张伟
            男 | 28 岁 | 上海 | zhangwei@example.com
            求职意向：Java 后端开发工程师
            工作经历：某科技公司 Java 开发 3 年
            技能：Java, Spring Boot, MySQL, Redis
            """;

    private String token;
    private long resumeId;

    @BeforeEach
    void setUpTestData() {
        token = loginAsUser();
        resumeId = uploadResume(token, "张伟-简历.txt", SAMPLE_RESUME).assertSuccess().longId();
        jdbc.update("UPDATE resume SET raw_content = ?, parse_status = 'SUCCESS' WHERE id = ?",
                SAMPLE_RESUME, resumeId);

        when(aiServiceClient.analyzeResume(any())).thenReturn(new AiServiceClient.ResumeAnalyzeData(
                92.0,
                "技术背景扎实，建议补充架构设计量化指标",
                List.of("技术栈匹配度高"),
                List.of(),
                false));
    }

    @Test
    @DisplayName("异步提交简历优化任务成功：返回 PENDING 状态与预计耗时，后台异步执行成功")
    void submitResumeOptimizeTaskSuccess() throws InterruptedException {
        TaskSubmitDTO dto = new TaskSubmitDTO();
        dto.setTaskType(AsyncTaskType.RESUME_OPTIMIZE.getCode());
        dto.setBizId(String.valueOf(resumeId));
        dto.setParams(Map.of("targetJobTitle", "高级Java工程师"));

        ApiResult result = post("/app/tasks/submit", token, dto).assertSuccess();
        String taskId = result.str("taskId");

        assertThat(taskId).isNotBlank().startsWith("task_");
        assertThat(result.str("status")).isEqualTo(AsyncTaskStatus.PENDING);
        assertThat(result.data().get("estimatedSeconds").asInt()).isEqualTo(90);

        // 异步等待后台线程池消费完成
        boolean finished = false;
        for (int i = 0; i < 30; i++) {
            String status = jdbc.queryForObject(
                    "SELECT status FROM sys_async_task WHERE id = ?", String.class, taskId);
            if (AsyncTaskStatus.SUCCESS.equals(status)) {
                finished = true;
                break;
            }
            Thread.sleep(100);
        }
        assertThat(finished).as("后台异步任务应在 3 秒内执行完毕并置为 SUCCESS").isTrue();
    }

    @Test
    @DisplayName("5分钟幂等防并发：相同入参重复提交返回已有 taskId，不重复建任务")
    void submitIdempotentReturnsSameTaskId() {
        // 先插一条 5 分钟内的活跃任务
        jdbc.update("""
                INSERT INTO sys_async_task (id, user_id, task_type, biz_id, status, progress, current_stage, created_at, updated_at)
                VALUES ('task_active_exist', ?, 'RESUME_OPTIMIZE', ?, 'RUNNING', 20, 'OPTIMIZING', NOW(), NOW())
                """, userId(USER_NAME), String.valueOf(resumeId));

        TaskSubmitDTO dto = new TaskSubmitDTO();
        dto.setTaskType(AsyncTaskType.RESUME_OPTIMIZE.getCode());
        dto.setBizId(String.valueOf(resumeId));

        ApiResult result = post("/app/tasks/submit", token, dto).assertSuccess();
        assertThat(result.str("taskId")).isEqualTo("task_active_exist");

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_async_task WHERE user_id = ? AND task_type = ? AND biz_id = ?",
                Integer.class, userId(USER_NAME), AsyncTaskType.RESUME_OPTIMIZE.getCode(), String.valueOf(resumeId));
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("查询活跃任务：存在活跃任务返回详情，不存在时返回 null")
    void getActiveTaskWhenPendingAndWhenNone() {
        jdbc.update("""
                INSERT INTO sys_async_task (id, user_id, task_type, biz_id, status, progress, current_stage, created_at, updated_at)
                VALUES ('task_active_123', ?, 'RESUME_OPTIMIZE', ?, 'RUNNING', 50, 'MATCHING', NOW(), NOW())
                """, userId(USER_NAME), String.valueOf(resumeId));

        ApiResult active = get("/app/tasks/active?taskType=RESUME_OPTIMIZE&bizId=" + resumeId, token).assertSuccess();
        assertThat(active.str("taskId")).isEqualTo("task_active_123");
        assertThat(active.str("status")).isEqualTo(AsyncTaskStatus.RUNNING);
        assertThat(active.data().get("progress").asInt()).isEqualTo(50);

        ApiResult none = get("/app/tasks/active?taskType=RESUME_OPTIMIZE&bizId=999999", token).assertSuccess();
        assertThat(none.isDataNull()).isTrue();
    }

    @Test
    @DisplayName("单任务状态轮询：完成态直接携带业务 VO，越权查询返回 40401")
    void getTaskStatusSuccessAndUnauthorized() {
        jdbc.update("""
                INSERT INTO sys_async_task (id, user_id, task_type, biz_id, status, progress, current_stage, result_json, created_at, updated_at)
                VALUES ('task_succ_1', ?, 'RESUME_OPTIMIZE', ?, 'SUCCESS', 100, 'COMPLETED',
                        '{\"score\":95,\"feedback\":\"技能匹配度极高\"}', NOW(), NOW())
                """, userId(USER_NAME), String.valueOf(resumeId));

        ApiResult statusResult = get("/app/tasks/task_succ_1/status", token).assertSuccess();
        assertThat(statusResult.str("status")).isEqualTo(AsyncTaskStatus.SUCCESS);
        assertThat(statusResult.data().get("progress").asInt()).isEqualTo(100);
        assertThat(statusResult.data().get("result").get("score").asInt()).isEqualTo(95);
        assertThat(statusResult.data().get("result").get("feedback").asText()).isEqualTo("技能匹配度极高");

        Long otherUserId = createAccount("other_candidate");
        String otherToken = loginRaw("/app/auth/login", "other_candidate", TEST_PASSWORD).assertSuccess().str("accessToken");
        get("/app/tasks/task_succ_1/status", otherToken).assertCode(ErrorCode.RESOURCE_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("参数与归属校验：非法任务类型报 40001，访问不存在的资源报 40401")
    void submitWithInvalidResourceOrTypeReturnsError() {
        TaskSubmitDTO invalidTypeDto = new TaskSubmitDTO();
        invalidTypeDto.setTaskType("UNKNOWN_TYPE");
        invalidTypeDto.setBizId(String.valueOf(resumeId));
        post("/app/tasks/submit", token, invalidTypeDto).assertCode(ErrorCode.PARAM_INVALID.getCode());

        TaskSubmitDTO notFoundDto = new TaskSubmitDTO();
        notFoundDto.setTaskType(AsyncTaskType.RESUME_OPTIMIZE.getCode());
        notFoundDto.setBizId("88888888");
        post("/app/tasks/submit", token, notFoundDto).assertCode(ErrorCode.RESOURCE_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("SSE 实时流订阅接口验证：正确返回 text/event-stream 响应")
    void subscribeTaskStreamReturnsEventStream() {
        jdbc.update("""
                INSERT INTO sys_async_task (id, user_id, task_type, biz_id, status, progress, current_stage, created_at, updated_at)
                VALUES ('task_sse_1', ?, 'RESUME_OPTIMIZE', ?, 'SUCCESS', 100, 'COMPLETED', NOW(), NOW())
                """, userId(USER_NAME), String.valueOf(resumeId));

        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.TEXT_EVENT_STREAM));
        headers.setBearerAuth(token);

        ResponseEntity<String> resp = rest.exchange(
                "/app/tasks/task_sse_1/stream",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getHeaders().getContentType()).isNotNull();
        assertThat(resp.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_EVENT_STREAM)).isTrue();
        assertThat(resp.getBody()).contains("task_event");
    }
}
