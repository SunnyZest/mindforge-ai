package com.zest.mindforgeai.client.ai.salary.dto;

import java.math.BigDecimal;
import java.util.List;

/** userId 仅用于 Python 用量记账，不参与估算。 */
public record SalaryEstimateRequest(String userId,
                                    String city,
                                    String position,
                                    Integer yearsOfExperience,
                                    String education,
                                    String companyType,
                                    List<String> skills,
                                    BigDecimal currentAnnualSalary) {
}