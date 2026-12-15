package com.zest.mindforgeai.client.ai.resume;

import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/** 简历解析、优化分析、人岗匹配。 */
@Component
public class AiResumeClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiResumeClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public ResumeParseResponse parseResume(ResumeParseRequest request) {
        AiEnvelope<ResumeParseResponse> envelope = callExecutor.post(
                restClients.main(), PATH_RESUME_PARSE, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public ResumeAnalyzeResponse analyzeResume(ResumeAnalyzeRequest request) {
        AiEnvelope<ResumeAnalyzeResponse> envelope = callExecutor.post(
                restClients.main(), PATH_RESUME_ANALYZE, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public ResumeMatchResponse matchResume(ResumeMatchRequest request) {
        AiEnvelope<ResumeMatchResponse> envelope = callExecutor.post(
                restClients.main(), PATH_RESUME_MATCH, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }
}