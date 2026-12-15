package com.zest.mindforgeai.client.ai.calendar;

import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractRequest;
import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractResponse;
import com.zest.mindforgeai.client.ai.calendar.dto.UrlExtractRequest;
import com.zest.mindforgeai.client.ai.calendar.dto.UrlExtractResponse;
import com.zest.mindforgeai.client.ai.transport.AiCallExecutor;
import com.zest.mindforgeai.client.ai.transport.AiEnvelope;
import com.zest.mindforgeai.client.ai.transport.AiRestClients;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import static com.zest.mindforgeai.client.ai.AiServiceConstants.*;

/** 网页正文提取与面试邀约抽取。 */
@Component
public class AiCalendarClient {

    private final AiRestClients restClients;
    private final AiCallExecutor callExecutor;

    public AiCalendarClient(AiRestClients restClients, AiCallExecutor callExecutor) {
        this.restClients = restClients;
        this.callExecutor = callExecutor;
    }

    public UrlExtractResponse extractUrl(String url) {
        AiEnvelope<UrlExtractResponse> envelope = callExecutor.post(
                restClients.main(), PATH_URL_EXTRACT, new UrlExtractRequest(url),
                new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }

    public InvitationExtractResponse extractInvitation(InvitationExtractRequest request) {
        AiEnvelope<InvitationExtractResponse> envelope = callExecutor.post(
                restClients.invitation(), PATH_INVITATION_EXTRACT, request,
                new ParameterizedTypeReference<>() {
                });
        return envelope.data();
    }
}