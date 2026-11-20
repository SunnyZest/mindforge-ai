package com.zest.mindforgeai.common.exception;

import com.zest.mindforgeai.common.constant.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UnifiedExceptionHierarchyTest {

    @Test
    @DisplayName("BizException 各构造器正常工作，且能正确解析 ErrorCode")
    void bizExceptionConstructors() {
        BizException ex1 = new BizException(ErrorCode.USER_NOT_FOUND);
        assertThat(ex1.getCode()).isEqualTo(40401);
        assertThat(ex1.getMessage()).isEqualTo(ErrorCode.USER_NOT_FOUND.getMessage());
        assertThat(ex1.getErrorCode()).contains(ErrorCode.USER_NOT_FOUND);

        BizException ex2 = new BizException(ErrorCode.PARAM_INVALID, "自定义消息");
        assertThat(ex2.getCode()).isEqualTo(40001);
        assertThat(ex2.getMessage()).isEqualTo("自定义消息");

        Throwable cause = new IllegalArgumentException("root");
        BizException ex3 = new BizException(ErrorCode.SYSTEM_ERROR, cause);
        assertThat(ex3.getCause()).isEqualTo(cause);

        BizException ex4 = new BizException(ErrorCode.SYSTEM_ERROR, "有原因的消息", cause);
        assertThat(ex4.getMessage()).isEqualTo("有原因的消息");
        assertThat(ex4.getCause()).isEqualTo(cause);

        BizException ex5 = new BizException(99999, "未注册错误码");
        assertThat(ex5.getCode()).isEqualTo(99999);
        assertThat(ex5.getErrorCode()).isEmpty();
    }

    @Test
    @DisplayName("ResourceNotFoundException 语义子类正确继承并格式化")
    void resourceNotFoundException() {
        ResourceNotFoundException ex1 = new ResourceNotFoundException();
        assertThat(ex1.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode());

        ResourceNotFoundException ex2 = new ResourceNotFoundException("找不到资源");
        assertThat(ex2.getMessage()).isEqualTo("找不到资源");

        ResourceNotFoundException ex3 = new ResourceNotFoundException(ErrorCode.RESUME_NOT_FOUND);
        assertThat(ex3.getCode()).isEqualTo(ErrorCode.RESUME_NOT_FOUND.getCode());

        ResourceNotFoundException ex4 = new ResourceNotFoundException("简历", 10086L);
        assertThat(ex4.getMessage()).isEqualTo("资源 [简历] (标识: 10086) 不存在");
    }

    @Test
    @DisplayName("其他语义子类正常实例化且默认代码正确")
    void otherSubclasses() {
        ParamInvalidException p = new ParamInvalidException("参数不对");
        assertThat(p.getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        UnauthorizedException u = new UnauthorizedException();
        assertThat(u.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        ForbiddenException f = new ForbiddenException();
        assertThat(f.getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        ConflictException c = new ConflictException("冲突了");
        assertThat(c.getCode()).isEqualTo(ErrorCode.STATUS_CONFLICT.getCode());

        RateLimitException r = new RateLimitException();
        assertThat(r.getCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode());

        ThirdPartyServiceException t = new ThirdPartyServiceException("AI 不通");
        assertThat(t.getCode()).isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode());

        FileOperationException file = new FileOperationException("不支持的格式");
        assertThat(file.getCode()).isEqualTo(ErrorCode.FILE_TYPE_UNSUPPORTED.getCode());
    }
}
