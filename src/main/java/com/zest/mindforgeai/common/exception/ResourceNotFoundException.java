package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;

/**
 * 资源不存在异常（404 系列业务异常）
 *
 * @author crx
 * @since 2026-11-20
 */
public class ResourceNotFoundException extends BizException {

    public ResourceNotFoundException() {
        super(ErrorCode.RESOURCE_NOT_FOUND);
    }

    public ResourceNotFoundException(String message) {
        super(ErrorCode.RESOURCE_NOT_FOUND, message);
    }

    public ResourceNotFoundException(ErrorCode errorCode) {
        super(errorCode);
    }

    public ResourceNotFoundException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    /**
     * 针对指定资源类型与唯一标识的便捷构造器。
     * 例如：new ResourceNotFoundException("简历", 123) -> "资源 [简历] (标识: 123) 不存在"
     *
     * @param resourceType 资源名称或类型
     * @param identifier   资源 ID 或编号
     */
    public ResourceNotFoundException(String resourceType, Object identifier) {
        super(ErrorCode.RESOURCE_NOT_FOUND, String.format("资源 [%s] (标识: %s) 不存在", resourceType, identifier));
    }
}
