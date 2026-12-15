package com.zest.mindforgeai.client.ai.resume.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * structured 是嵌套 JSON，可原样写入 JSON 列；
 * rawText / pageCount 由 Python 提取后回传。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResumeParseResponse(String rawText,
                                  Integer pageCount,
                                  String summary,
                                  JsonNode structured,
                                  List<ResumeParseSkill> skills,
                                  Boolean truncated) {
}