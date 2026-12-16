package com.zest.mindforgeai.common.metrics;

import com.zest.mindforgeai.client.ai.AiServiceConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AI 调用路径 → 场景名")
class AiSceneNameResolverTest {

    @Test
    @DisplayName("去掉协议前缀并把分隔符转下划线")
    void resolveKnownPaths() {
        assertThat(AiSceneNameResolver.fromPath(AiServiceConstants.PATH_CHAT)).isEqualTo("RAG_CHAT");
        assertThat(AiSceneNameResolver.fromPath(AiServiceConstants.PATH_CHAT_STREAM))
                .isEqualTo("RAG_CHAT_STREAM");
        assertThat(AiSceneNameResolver.fromPath(AiServiceConstants.PATH_RESUME_PARSE))
                .isEqualTo("RESUMES_PARSE");
        assertThat(AiSceneNameResolver.fromPath(AiServiceConstants.PATH_INTERVIEW_REPORT))
                .isEqualTo("INTERVIEWS_REPORT");
        assertThat(AiSceneNameResolver.fromPath(AiServiceConstants.PATH_AGENT_MCP_DISCOVER))
                .isEqualTo("AGENT_MCP_DISCOVER");
    }

    @Test
    @DisplayName("空值与异常格式回退 UNKNOWN")
    void fallbackToUnknown() {
        assertThat(AiSceneNameResolver.fromPath(null)).isEqualTo("UNKNOWN");
        assertThat(AiSceneNameResolver.fromPath("  ")).isEqualTo("UNKNOWN");
        assertThat(AiSceneNameResolver.fromPath("/")).isEqualTo("UNKNOWN");
    }
}