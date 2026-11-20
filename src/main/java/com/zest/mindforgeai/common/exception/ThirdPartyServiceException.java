package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 外部第三方服务调用异常（如 AI 服务、向量数据库、邮件服务等）
 *
 * @author crx
 * @since 2026-11-20
 */
public class ThirdPartyServiceException extends BizException {

    public ThirdPartyServiceException(String message) {
        super(ErrorCode.AI_SERVICE_ERROR, message);
    }

    public ThirdPartyServiceException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public ThirdPartyServiceException(ErrorCode errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
