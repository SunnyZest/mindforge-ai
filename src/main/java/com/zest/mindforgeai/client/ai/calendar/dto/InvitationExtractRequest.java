package com.zest.mindforgeai.client.ai.calendar.dto;

/** text 与 fileType + contentBase64 二选一；userId 仅用于 Python 用量记账。 */
public record InvitationExtractRequest(String userId,
                                       String text,
                                       String fileType,
                                       String contentBase64) {
}