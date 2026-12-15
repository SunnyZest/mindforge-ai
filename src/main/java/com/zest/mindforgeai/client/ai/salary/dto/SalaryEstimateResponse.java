package com.zest.mindforgeai.client.ai.salary.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 金额单位是元；confidence 是模型自评，服务端还要再钳一次。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SalaryEstimateResponse(Double monthlyP50,
                                     Double monthlyP75,
                                     Double monthlyP90,
                                     Double annualP50,
                                     Double annualP75,
                                     Double annualP90,
                                     Integer monthsPerYear,
                                     String confidence,
                                     List<String> basis,
                                     List<String> factors) {
}