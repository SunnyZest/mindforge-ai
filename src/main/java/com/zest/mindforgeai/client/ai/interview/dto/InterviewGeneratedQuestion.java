package com.zest.mindforgeai.client.ai.interview.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** questionNo 由 Python 重排为 1..N，可直接作为 interview_question.question_no。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InterviewGeneratedQuestion(Integer questionNo,
                                         String questionType,
                                         String question,
                                         List<String> expectedPoints,
                                         String difficulty) {
}