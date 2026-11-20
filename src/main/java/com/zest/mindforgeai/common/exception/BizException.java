package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;
import lombok.Getter;

import java.util.Optional;

/**
 * 统一业务异常基类，由 GlobalExceptionHandler 统一转成 Result 返回前端。
 * <p>
 * 支持根据业务语义派生具体的子类异常（如 ResourceNotFoundException, ParamInvalidException 等），
 * 亦可直接通过 ErrorCode 或自定义 code/message 实例化。
 *
 * @author crx
 * @since 2026-10-03
 */
@Getter
public class BizException extends RuntimeException {

    /** 错误码（数值对齐 ErrorCode 与 API 规范） */
    private final int code;

    public BizException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, Throwable cause) {
        super(errorCode.getMessage(), cause);
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.code = errorCode.getCode();
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BizException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /**
     * 获取对应的 ErrorCode 枚举（若为已知错误码）
     */
    public Optional<ErrorCode> getErrorCode() {
        return ErrorCode.fromCode(this.code);
    }
}
