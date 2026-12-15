package com.zest.mindforgeai.client.ai.interview;

import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeResponse;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGenerateRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGenerateResponse;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/** 模拟面试：出题、单题评分、复盘报告。 */
@Component
public class AiInterviewClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiInterviewClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public InterviewGenerateResponse generateQuestions(InterviewGenerateRequest request) {
        AiEnvelope<InterviewGenerateResponse> envelope = callExecutor.post(
                restClients.main(), PATH_INTERVIEW_GENERATE, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public InterviewAnalyzeResponse analyzeAnswer(InterviewAnalyzeRequest request) {
        AiEnvelope<InterviewAnalyzeResponse> envelope = callExecutor.post(
                restClients.main(), PATH_INTERVIEW_ANALYZE, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public InterviewReportResponse buildReport(InterviewReportRequest request) {
        AiEnvelope<InterviewReportResponse> envelope = callExecutor.post(
                restClients.main(), PATH_INTERVIEW_REPORT, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }
}