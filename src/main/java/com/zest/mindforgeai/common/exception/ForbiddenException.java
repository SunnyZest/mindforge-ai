package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 权限不足或禁止访问异常（403 系列业务异常）
 *
 * @author crx
 * @since 2026-11-20
 */
public class ForbiddenException extends BizException {

    public ForbiddenException() {
        super(ErrorCode.FORBIDDEN);
    }

    public ForbiddenException(String message) {
        super(ErrorCode.FORBIDDEN, message);
    }

    public ForbiddenException(ErrorCode errorCode) {
        super(errorCode);
    }

    public ForbiddenException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
