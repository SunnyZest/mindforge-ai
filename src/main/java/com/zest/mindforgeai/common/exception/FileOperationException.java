package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 文件上传、解析或存储异常
 *
 * @author crx
 * @since 2026-11-20
 */
public class FileOperationException extends BizException {

    public FileOperationException(String message) {
        super(ErrorCode.FILE_TYPE_UNSUPPORTED, message);
    }

    public FileOperationException(ErrorCode errorCode) {
        super(errorCode);
    }

    public FileOperationException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public FileOperationException(ErrorCode errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
