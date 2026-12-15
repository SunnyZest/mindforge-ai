package com.zest.mindforgeai.client.ai.job;

import com.zest.mindforgeai.client.ai.job.dto.JobParseRequest;
import com.zest.mindforgeai.client.ai.job.dto.JobParseResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.PATH_JOB_PARSE;

/** 职位 JD 解析。 */
@Component
public class AiJobClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiJobClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public JobParseResponse parseJob(JobParseRequest request) {
        AiEnvelope<JobParseResponse> envelope = callExecutor.post(
                restClients.main(), PATH_JOB_PARSE, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }
}