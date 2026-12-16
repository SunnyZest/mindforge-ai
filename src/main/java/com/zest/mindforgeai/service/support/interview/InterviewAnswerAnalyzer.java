package com.zest.mindforgeai.service.support.interview;

import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeResponse;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.pojo.entity.Interview;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import com.zest.mindforgeai.service.AiQuotaService;
import org.springframework.stereotype.Component;

/** 作答评分：先扣额度再调 AI，保证两条作答入口不会漏记账。 */
@Component
public class InterviewAnswerAnalyzer {

    private final AiServiceClient aiServiceClient;
    private final AiQuotaService aiQuotaService;
    private final InterviewVoAssembler assembler;

    public InterviewAnswerAnalyzer(AiServiceClient aiServiceClient,
                                   AiQuotaService aiQuotaService,
                                   InterviewVoAssembler assembler) {
        this.aiServiceClient = aiServiceClient;
        this.aiQuotaService = aiQuotaService;
        this.assembler = assembler;
    }

    public InterviewAnalyzeResponse analyze(Interview interview, InterviewQuestion question, String answer) {
        aiQuotaService.consume(AiQuotaScene.INTERVIEW_ANSWER, interview.getUserId());
        return aiServiceClient.analyzeAnswer(new InterviewAnalyzeRequest(
                String.valueOf(interview.getUserId()),
                String.valueOf(interview.getId()),
                question.getQuestion(),
                answer,
                assembler.parseStringList(question.getExpectedPoints()),
                interview.getInterviewType()));
    }
}