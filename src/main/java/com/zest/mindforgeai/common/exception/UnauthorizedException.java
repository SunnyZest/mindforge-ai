package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 身份未认证或凭证失效异常（401 系列业务异常）
 *
 * @author crx
 * @since 2026-11-20
 */
public class UnauthorizedException extends BizException {

    public UnauthorizedException() {
        super(ErrorCode.UNAUTHORIZED);
    }

    public UnauthorizedException(String message) {
        super(ErrorCode.UNAUTHORIZED, message);
    }

    public UnauthorizedException(ErrorCode errorCode) {
        super(errorCode);
    }

    public UnauthorizedException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
