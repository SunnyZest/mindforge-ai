package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 参数校验与格式非法异常（400 系列业务异常）
 *
 * @author crx
 * @since 2026-11-20
 */
public class ParamInvalidException extends BizException {

    public ParamInvalidException(String message) {
        super(ErrorCode.PARAM_INVALID, message);
    }

    public ParamInvalidException(ErrorCode errorCode) {
        super(errorCode);
    }

    public ParamInvalidException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public ParamInvalidException(String message, Throwable cause) {
        super(ErrorCode.PARAM_INVALID, message, cause);
    }
}
