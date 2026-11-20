package com.zest.mindforgeai.api;

import com.zest.mindforgeai.support.AbstractApiTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 用户全局后台 AI 慢任务表（user_ai_task）跨端持久化接口集成测试。
 *
 * @author crx
 * @since 2026-11-20
 */
@DisplayName("用户全局后台慢任务中心接口")
class UserAiTaskApiTest extends AbstractApiTest {

    private static final String PATH = "/ai-tasks";
    private static final String APP_PATH = "/app/ai-tasks";

    private String token;

    @BeforeEach
    void setUp() {
        token = loginAsUser();
    }

    @Test
    @DisplayName("慢任务全生命周期：创建RUNNING -> 查询活跃 -> 更新SUCCESS -> 查询近24小时历史 -> 删除")
    void taskLifecycleAndPersistence() {
        // 1. 创建慢任务
        var createRes = post(PATH, token, Map.of(
                "taskKey", "resume-optimize:101",
                "taskType", "resume",
                "title", "简历 AI 深度优化（个人总结）",
                "targetRoute", "/resumes/101",
                "elapsedSeconds", 0
        )).assertSuccess().data();

        String taskId = createRes.path("id").asText();
        assertThat(taskId).isNotBlank();
        assertThat(createRes.path("status").asText()).isEqualTo("RUNNING");
        assertThat(createRes.path("taskKey").asText()).isEqualTo("resume-optimize:101");

        // 2. GET /api/ai-tasks/active 能够查到当前 RUNNING 任务
        var activeRes = get(PATH + "/active", token).assertSuccess().data();
        assertThat(activeRes.isArray()).isTrue();
        assertThat(activeRes).hasSize(1);
        assertThat(activeRes.get(0).path("id").asText()).isEqualTo(taskId);
        assertThat(activeRes.get(0).path("status").asText()).isEqualTo("RUNNING");

        // 3. 更新为 SUCCESS 终态，存入耗时与 resultJson
        var updateRes = put(PATH + "/" + taskId, token, Map.of(
                "status", "SUCCESS",
                "elapsedSeconds", 128,
                "resultJson", "{\"optimizedContent\":\"精通高并发与分布式架构\",\"score\":96}"
        )).assertSuccess().data();

        assertThat(updateRes.path("status").asText()).isEqualTo("SUCCESS");
        assertThat(updateRes.path("elapsedSeconds").asInt()).isEqualTo(128);
        assertThat(updateRes.path("finishedAt").asText()).isNotBlank();
        assertThat(updateRes.path("result").path("score").asInt()).isEqualTo(96);

        // 4. 用户刷新或跨端访问：GET /api/ai-tasks/active 依然能查到该条 24 小时内已完成任务
        var historyRes = get(PATH + "/active", token).assertSuccess().data();
        assertThat(historyRes).hasSize(1);
        assertThat(historyRes.get(0).path("status").asText()).isEqualTo("SUCCESS");
        assertThat(historyRes.get(0).path("result").path("score").asInt()).isEqualTo(96);

        // 5. 验证双路由支持：/app/ai-tasks/active 同样能够访问
        var appHistoryRes = get(APP_PATH + "/active", token).assertSuccess().data();
        assertThat(appHistoryRes).hasSize(1);
        assertThat(appHistoryRes.get(0).path("id").asText()).isEqualTo(taskId);

        // 6. 删除任务
        delete(PATH + "/" + taskId, token).assertSuccess();

        // 7. 删除后查询为空数组 []
        var emptyRes = get(PATH + "/active", token).assertSuccess().data();
        assertThat(emptyRes.isArray()).isTrue();
        assertThat(emptyRes).isEmpty();
    }

    @Test
    @DisplayName("慢任务防并发与幂等：相同 taskKey 在 RUNNING 期间重复提交复用已有任务")
    void idempotentTaskKeyReusesRunningTask() {
        var firstRes = post(PATH, token, Map.of(
                "taskKey", "job-match:202:303",
                "taskType", "match",
                "title", "岗位匹配度分析",
                "targetRoute", "/jobs/202",
                "elapsedSeconds", 5
        )).assertSuccess().data();
        String firstId = firstRes.path("id").asText();

        // 重复提交相同 taskKey
        var secondRes = post(PATH, token, Map.of(
                "taskKey", "job-match:202:303",
                "taskType", "match",
                "title", "岗位匹配度分析",
                "targetRoute", "/jobs/202",
                "elapsedSeconds", 10
        )).assertSuccess().data();
        String secondId = secondRes.path("id").asText();

        assertThat(secondId).isEqualTo(firstId);

        // 验证数据库中仅有一条记录
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_ai_task WHERE task_key = ?",
                Integer.class, "job-match:202:303");
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("多租户权限隔离：普通用户无法查询或操作其他用户的慢任务")
    void userIsolation() {
        var userTask = post(PATH, token, Map.of(
                "taskKey", "interview:user1",
                "taskType", "interview",
                "title", "用户1面试考卷",
                "targetRoute", "/interviews/1"
        )).assertSuccess().data();
        String userTaskId = userTask.path("id").asText();

        // 登录另一用户
        createAccount("ai_task_other_user");
        String otherToken = loginRaw("/app/auth/login", "ai_task_other_user", TEST_PASSWORD)
                .assertSuccess().str("accessToken");

        // 另一用户查询 active 慢任务应为空列表
        var otherActive = get(PATH + "/active", otherToken).assertSuccess().data();
        assertThat(otherActive.isArray()).isTrue();
        assertThat(otherActive).isEmpty();

        // 另一用户尝试更新该任务应抛出 404/RESOURCE_NOT_FOUND 业务异常
        put(PATH + "/" + userTaskId, otherToken, Map.of("status", "SUCCESS"))
                .assertCode(com.zest.mindforgeai.common.constant.ErrorCode.RESOURCE_NOT_FOUND.getCode());
    }
}
