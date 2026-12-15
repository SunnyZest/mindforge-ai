package com.zest.mindforgeai.client;

import com.zest.mindforgeai.client.ai.agent.AiAgentClient;
import com.zest.mindforgeai.client.ai.agent.dto.AgentRuntimeStatusResponse;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestRequest;
import com.zest.mindforgeai.client.ai.agent.dto.AgentToolTestResponse;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverRequest;
import com.zest.mindforgeai.client.ai.agent.dto.McpDiscoverResponse;
import com.zest.mindforgeai.client.ai.calendar.AiCalendarClient;
import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractRequest;
import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractResponse;
import com.zest.mindforgeai.client.ai.calendar.dto.UrlExtractResponse;
import com.zest.mindforgeai.client.ai.chat.AiChatClient;
import com.zest.mindforgeai.client.ai.chat.ChatStreamHandler;
import com.zest.mindforgeai.client.ai.chat.dto.ChatRequest;
import com.zest.mindforgeai.client.ai.chat.dto.ChatResponse;
import com.zest.mindforgeai.client.ai.chat.dto.SearchRequest;
import com.zest.mindforgeai.client.ai.chat.dto.SearchResponse;
import com.zest.mindforgeai.client.ai.interview.AiInterviewClient;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeResponse;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGenerateRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewGenerateResponse;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportRequest;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewReportResponse;
import com.zest.mindforgeai.client.ai.job.AiJobClient;
import com.zest.mindforgeai.client.ai.job.dto.JobParseRequest;
import com.zest.mindforgeai.client.ai.job.dto.JobParseResponse;
import com.zest.mindforgeai.client.ai.platform.AiPlatformClient;
import com.zest.mindforgeai.client.ai.platform.dto.AiStatus;
import com.zest.mindforgeai.client.ai.platform.dto.EffectiveConfigResponse;
import com.zest.mindforgeai.client.ai.resume.AiResumeClient;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeAnalyzeResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeMatchResponse;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseRequest;
import com.zest.mindforgeai.client.ai.resume.dto.ResumeParseResponse;
import com.zest.mindforgeai.client.ai.salary.AiSalaryClient;
import com.zest.mindforgeai.client.ai.salary.dto.SalaryEstimateRequest;
import com.zest.mindforgeai.client.ai.salary.dto.SalaryEstimateResponse;
import org.springframework.stereotype.Component;

/**
 * AI 服务门面，只做领域 client 的委托。
 * 新代码可以直接依赖具体领域 client；这个类保留是为了不打断既有调用方。
 */
@Component
public class AiServiceClient {

    private final AiChatClient chatClient;
    private final AiResumeClient resumeClient;
    private final AiInterviewClient interviewClient;
    private final AiJobClient jobClient;
    private final AiSalaryClient salaryClient;
    private final AiCalendarClient calendarClient;
    private final AiPlatformClient platformClient;
    private final AiAgentClient agentClient;

    public AiServiceClient(AiChatClient chatClient,
                           AiResumeClient resumeClient,
                           AiInterviewClient interviewClient,
                           AiJobClient jobClient,
                           AiSalaryClient salaryClient,
                           AiCalendarClient calendarClient,
                           AiPlatformClient platformClient,
                           AiAgentClient agentClient) {
        this.chatClient = chatClient;
        this.resumeClient = resumeClient;
        this.interviewClient = interviewClient;
        this.jobClient = jobClient;
        this.salaryClient = salaryClient;
        this.calendarClient = calendarClient;
        this.platformClient = platformClient;
        this.agentClient = agentClient;
    }

    public ChatResponse chat(ChatRequest request) {
        return chatClient.chat(request);
    }

    public SearchResponse search(SearchRequest request) {
        return chatClient.search(request);
    }

    public void chatStream(ChatRequest request, ChatStreamHandler handler) {
        chatClient.chatStream(request, handler);
    }

    public ResumeParseResponse parseResume(ResumeParseRequest request) {
        return resumeClient.parseResume(request);
    }

    public ResumeAnalyzeResponse analyzeResume(ResumeAnalyzeRequest request) {
        return resumeClient.analyzeResume(request);
    }

    public ResumeMatchResponse matchResume(ResumeMatchRequest request) {
        return resumeClient.matchResume(request);
    }

    public JobParseResponse parseJob(JobParseRequest request) {
        return jobClient.parseJob(request);
    }

    public SalaryEstimateResponse estimateSalary(SalaryEstimateRequest request) {
        return salaryClient.estimateSalary(request);
    }

    public InterviewGenerateResponse generateQuestions(InterviewGenerateRequest request) {
        return interviewClient.generateQuestions(request);
    }

    public InterviewAnalyzeResponse analyzeAnswer(InterviewAnalyzeRequest request) {
        return interviewClient.analyzeAnswer(request);
    }

    public InterviewReportResponse buildReport(InterviewReportRequest request) {
        return interviewClient.buildReport(request);
    }

    public UrlExtractResponse extractUrl(String url) {
        return calendarClient.extractUrl(url);
    }

    public InvitationExtractResponse extractInvitation(InvitationExtractRequest request) {
        return calendarClient.extractInvitation(request);
    }

    public AiStatus status() {
        return platformClient.status();
    }

    public EffectiveConfigResponse effectiveConfig() {
        return platformClient.effectiveConfig();
    }

    public McpDiscoverResponse discoverMcpTools(McpDiscoverRequest request) {
        return agentClient.discoverMcpTools(request);
    }

    public AgentToolTestResponse testAgentTool(AgentToolTestRequest request) {
        return agentClient.testAgentTool(request);
    }

    public AgentRuntimeStatusResponse getAgentRuntimeStatus() {
        return agentClient.getRuntimeStatus();
    }

    public AgentRuntimeStatusResponse refreshAgentConfig() {
        return agentClient.refreshConfig();
    }

    public void refreshAgentConfigQuietly() {
        agentClient.refreshConfigQuietly();
    }
}