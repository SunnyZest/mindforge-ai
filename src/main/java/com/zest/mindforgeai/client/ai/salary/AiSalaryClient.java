package com.zest.mindforgeai.client.ai.salary;

import com.zest.mindforgeai.client.ai.salary.dto.SalaryEstimateRequest;
import com.zest.mindforgeai.client.ai.salary.dto.SalaryEstimateResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.PATH_SALARY_ESTIMATE;

/** 薪酬估算。 */
@Component
public class AiSalaryClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiSalaryClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public SalaryEstimateResponse estimateSalary(SalaryEstimateRequest request) {
        AiEnvelope<SalaryEstimateResponse> envelope = callExecutor.post(
                restClients.main(), PATH_SALARY_ESTIMATE, request, new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }
}