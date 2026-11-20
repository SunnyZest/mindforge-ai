package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 资源状态冲突或数据重复异常（409 系列业务异常）
 *
 * @author crx
 * @since 2026-11-20
 */
public class ConflictException extends BizException {

    public ConflictException(String message) {
        super(ErrorCode.STATUS_CONFLICT, message);
    }

    public ConflictException(ErrorCode errorCode) {
        super(errorCode);
    }

    public ConflictException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
