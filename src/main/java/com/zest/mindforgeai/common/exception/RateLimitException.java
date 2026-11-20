package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 请求过于频繁或操作限流异常（429 系列业务异常）
 *
 * @author crx
 * @since 2026-11-20
 */
public class RateLimitException extends BizException {

    public RateLimitException() {
        super(ErrorCode.TOO_MANY_REQUESTS);
    }

    public RateLimitException(String message) {
        super(ErrorCode.TOO_MANY_REQUESTS, message);
    }

    public RateLimitException(ErrorCode errorCode) {
        super(errorCode);
    }

    public RateLimitException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
