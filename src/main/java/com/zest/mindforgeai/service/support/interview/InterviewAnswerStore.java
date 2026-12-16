package com.zest.mindforgeai.service.support.interview;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zest.mindforgeai.client.ai.interview.dto.InterviewAnalyzeResponse;
import com.zest.mindforgeai.mapper.InterviewQuestionMapper;
import com.zest.mindforgeai.pojo.entity.InterviewQuestion;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 单题作答落库：回答 + 分析 JSON + 分数（一个短事务）。 */
@Slf4j
@Component
public class InterviewAnswerStore {

    private final InterviewQuestionMapper questionMapper;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public InterviewAnswerStore(InterviewQuestionMapper questionMapper,
                                TransactionTemplate transactionTemplate,
                                ObjectMapper objectMapper) {
        this.questionMapper = questionMapper;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    public void save(Long questionId, String answer, InterviewAnalyzeResponse data) {
        transactionTemplate.executeWithoutResult(tx ->
                questionMapper.update(null, new LambdaUpdateWrapper<InterviewQuestion>()
                        .eq(InterviewQuestion::getId, questionId)
                        .set(InterviewQuestion::getUserAnswer, answer)
                        // 存整段分析 JSON：报告时要原样取出来喂给模型
                        .set(InterviewQuestion::getAiAnalysis, toJson(data))
                        .set(InterviewQuestion::getScore, toDecimal(data.score()))
                        .set(InterviewQuestion::getAnsweredAt, LocalDateTime.now())));
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("序列化失败，按空处理：{}", e.getMessage());
            return null;
        }
    }

    /** 用 valueOf 而不是 new BigDecimal(double)，避免 3.5 变成 3.5000000000000004。 */
    private BigDecimal toDecimal(Double value) {
        return value == null ? null : BigDecimal.valueOf(value);
    }
}