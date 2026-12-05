package com.zest.mindforgeai.handler;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.exception.ConflictException;
import com.zest.mindforgeai.common.exception.ForbiddenException;
import com.zest.mindforgeai.common.exception.ParamInvalidException;
import com.zest.mindforgeai.common.exception.RateLimitException;
import com.zest.mindforgeai.common.exception.ResourceNotFoundException;
import com.zest.mindforgeai.common.exception.UnauthorizedException;
import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.service.AuditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailSendException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AccountExpiredException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.LockedException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.multipart.MultipartException;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 全局异常处理器的全覆盖测试。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler =
            new GlobalExceptionHandler(mock(AuditService.class));

    @Test
    @DisplayName("BizException 及其语义子类映射到对应的 HTTP 状态码与信封")
    void handleBiz_subclasses() {
        // 404
        ResponseEntity<Result<Void>> notFound =
                handler.handleBiz(new ResourceNotFoundException("用户", 42));
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getBody()).isNotNull();
        assertThat(notFound.getBody().getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode());
        assertThat(notFound.getBody().getMessage()).contains("用户", "42");

        // 400
        ResponseEntity<Result<Void>> badParam =
                handler.handleBiz(new ParamInvalidException("手机号格式不正确"));
        assertThat(badParam.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badParam.getBody().getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        // 401
        ResponseEntity<Result<Void>> unauth = handler.handleBiz(new UnauthorizedException());
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauth.getBody().getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());

        // 403
        ResponseEntity<Result<Void>> forbidden = handler.handleBiz(new ForbiddenException());
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody().getCode()).isEqualTo(ErrorCode.FORBIDDEN.getCode());

        // 409
        ResponseEntity<Result<Void>> conflict = handler.handleBiz(new ConflictException("状态冲突"));
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody().getCode()).isEqualTo(ErrorCode.STATUS_CONFLICT.getCode());

        // 429
        ResponseEntity<Result<Void>> rateLimit = handler.handleBiz(new RateLimitException());
        assertThat(rateLimit.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(rateLimit.getBody().getCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS.getCode());
    }

    @Test
    @DisplayName("IllegalArgumentException 映射到 400 PARAM_INVALID，且不回显原始 message")
    void handleIllegalArgument() {
        ResponseEntity<Result<Void>> response =
                handler.handleIllegalArgument(new IllegalArgumentException("密码不能包含空格"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        assertThat(response.getBody().getMessage()).isEqualTo(ErrorCode.PARAM_INVALID.getMessage());
    }

    @Test
    @DisplayName("IllegalStateException 映射到 409 STATUS_CONFLICT，且不回显原始 message")
    void handleIllegalState() {
        ResponseEntity<Result<Void>> response =
                handler.handleIllegalState(new IllegalStateException("当前面试已结束，不能再次作答"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.STATUS_CONFLICT.getCode());
        assertThat(response.getBody().getMessage()).isEqualTo(ErrorCode.STATUS_CONFLICT.getMessage());
    }

    @Test
    @DisplayName("MissingRequestHeaderException 映射到 400 并提示具体缺失头")
    void handleMissingHeader() {
        MissingRequestHeaderException ex =
                new MissingRequestHeaderException("X-Secondary-Confirm-Token", null);
        ResponseEntity<Result<Void>> response = handler.handleMissingHeader(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
        assertThat(response.getBody().getMessage()).contains("X-Secondary-Confirm-Token");
    }

    @Test
    @DisplayName("ServletRequestBindingException 映射到 400")
    void handleServletRequestBinding() {
        ServletRequestBindingException ex = new ServletRequestBindingException("Binding error");
        ResponseEntity<Result<Void>> response = handler.handleServletRequestBinding(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("HttpMediaTypeNotSupportedException 映射到 415 MEDIA_TYPE_UNSUPPORTED")
    void handleMediaTypeNotSupported() {
        HttpMediaTypeNotSupportedException ex =
                new HttpMediaTypeNotSupportedException(MediaType.APPLICATION_XML, java.util.List.of(MediaType.APPLICATION_JSON));
        ResponseEntity<Result<Void>> response = handler.handleMediaTypeNotSupported(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.MEDIA_TYPE_UNSUPPORTED.getCode());
        assertThat(response.getBody().getMessage()).contains("application/xml");
    }

    @Test
    @DisplayName("HttpMediaTypeNotAcceptableException 映射到 406 NOT_ACCEPTABLE")
    void handleMediaTypeNotAcceptable() {
        HttpMediaTypeNotAcceptableException ex =
                new HttpMediaTypeNotAcceptableException("Not acceptable");
        ResponseEntity<Result<Void>> response = handler.handleMediaTypeNotAcceptable(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_ACCEPTABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("DataIntegrityViolationException 映射到 409 DATA_INTEGRITY_VIOLATION")
    void handleDataIntegrityViolation() {
        DataIntegrityViolationException ex =
                new DataIntegrityViolationException("foreign key constraint fails");
        ResponseEntity<Result<Void>> response = handler.handleDataIntegrityViolation(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.DATA_INTEGRITY_VIOLATION.getCode());
    }

    @Test
    @DisplayName("Security 账号锁定与过期映射到对应错误码")
    void handleSecurityAccountExceptions() {
        ResponseEntity<Result<Void>> locked = handler.handleLocked(new LockedException("locked"));
        assertThat(locked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(locked.getBody().getCode()).isEqualTo(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS.getCode());

        ResponseEntity<Result<Void>> expired =
                handler.handleAccountExpired(new AccountExpiredException("expired"));
        assertThat(expired.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(expired.getBody().getCode()).isEqualTo(ErrorCode.ACCOUNT_DISABLED.getCode());

        ResponseEntity<Result<Void>> credExpired =
                handler.handleCredentialsExpired(new CredentialsExpiredException("cred expired"));
        assertThat(credExpired.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(credExpired.getBody().getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.getCode());
    }

    @Test
    @DisplayName("MailException 映射到 503 EMAIL_SEND_FAILED")
    void handleMailException() {
        MailSendException ex = new MailSendException("SMTP connection failed");
        ResponseEntity<Result<Void>> response = handler.handleMailException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.EMAIL_SEND_FAILED.getCode());
    }

    @Test
    @DisplayName("MultipartException 映射到 400 REQUEST_MALFORMED")
    void handleMultipartException() {
        MultipartException ex = new MultipartException("Malformed boundary");
        ResponseEntity<Result<Void>> response = handler.handleMultipartException(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.REQUEST_MALFORMED.getCode());
    }

    @Test
    @DisplayName("响应已提交时兜底不写响应体（返回 null）—— 避免二次抛错刷 ERROR")
    void handleOther_committedResponse_skipsBody() {
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/app/conversations/1/messages/stream");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setCommitted(true);

        ResponseEntity<Result<Void>> result =
                handler.handleOther(new IOException("你的主机中的软件中止了一个已建立的连接。"), request, response);

        assertThat(result).isNull();
    }

    @Test
    @DisplayName("响应未提交时兜底仍返回 500 + 统一信封")
    void handleOther_notCommitted_returnsEnvelope() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/app/anything");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<Result<Void>> result =
                handler.handleOther(new RuntimeException("boom"), request, response);

        assertThat(result).isNotNull();
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().getCode()).isEqualTo(ErrorCode.SYSTEM_ERROR.getCode());
    }
}
