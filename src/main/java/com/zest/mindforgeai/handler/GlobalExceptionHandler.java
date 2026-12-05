package com.zest.mindforgeai.handler;

import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.result.Result;
import com.zest.mindforgeai.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mail.MailException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AccountExpiredException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

/**
 * 全局异常处理：统一转成 Result 返回前端
 *
 * @author crx
 * @since 2026-10-03
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private final AuditService auditService;

    public GlobalExceptionHandler(AuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * 统一构造错误响应。
     * <p>
     * ⚠️ <b>必须显式带上 {@code Content-Type: application/json}</b>。错误响应永远是 JSON，
     * 但内容协商看的是<b>请求的 {@code Accept} 头</b> —— 流式对话接口
     * （{@code /app/conversations/{id}/messages/stream}）的前端按 SSE 约定会发
     * {@code Accept: text/event-stream}，此时 Jackson 转换器「不可接受」，
     * 写错误体时抛 {@code HttpMediaTypeNotAcceptableException}：客户端拿到的是
     * <b>500</b> 而不是本该有的 404 / 400，日志里还多一条
     * 「Failure in @ExceptionHandler」ERROR。
     * <p>
     * 提前把响应头的内容类型钉死成 JSON，{@code AbstractMessageConverterMethodProcessor}
     * 就会走 {@code isContentTypePreset} 分支、<b>跳过内容协商</b>，正常写出 JSON。
     */
    private static ResponseEntity<Result<Void>> json(HttpStatus status, Result<Void> body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /**
     * 业务异常（包含 BizException 及其所有派生子类，如 ResourceNotFoundException、ParamInvalidException 等）。
     * <p>
     * 错误码前三位即 HTTP 状态码（40301 → 403、40901 → 409、40401 → 404），
     * 据此设置响应状态，与 Security 层的 401 / 403 保持一致；非法状态码兜底成 500。
     */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<Result<Void>> handleBiz(BizException e) {
        HttpStatus status = HttpStatus.resolve(e.getCode() / 100);
        log.warn("业务异常 code={} message={}", e.getCode(), e.getMessage());
        return json(status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR,
                Result.fail(e.getCode(), e.getMessage()));
    }

    /**
     * 非法参数异常（Java 常用断言/校验兜底） → 40001。
     * <p>
     * ⚠️ 默认<b>不回显</b>原始 message：{@code IllegalArgumentException} 也可能来自
     * JDK / 第三方库（Base64 解码、日期解析、反射参数错误…），原文里常带类名、
     * 字段名甚至内部路径。需要给用户看的原因，请显式抛 {@link BizException}
     * （或 {@code ParamInvalidException}）并自带安全文案。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Result<Void>> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("非法参数异常：{}", e.getMessage());
        return json(HttpStatus.BAD_REQUEST, Result.fail(ErrorCode.PARAM_INVALID));
    }

    /**
     * 状态冲突异常（前置状态不满足或状态机校验未通过） → 40902。
     * <p>
     * 同样不回显原始 message —— 它可能是 JDK / 容器抛出的内部状态错误。
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Result<Void>> handleIllegalState(IllegalStateException e) {
        log.warn("业务状态机异常：{}", e.getMessage());
        return json(HttpStatus.CONFLICT, Result.fail(ErrorCode.STATUS_CONFLICT));
    }

    /**
     * 数据库访问异常 → 50001。
     * <p>
     * <b>为什么必须单独接</b>：MyBatis-Plus 3.5.9+ 部分场景会把 {@code SQLException}
     * 包成 {@code MyBatisSystemException} / {@code PersistenceException}，而不是
     * Spring 的 {@link DataAccessException}；若落到最后的 {@code Exception} 兜底，
     * 虽然同样只回 50001，但日志里缺少「这是数据库问题」的明确标记。
     * 这里显式接一层，既能给出稳定的错误码，也方便在日志里按类型聚合。
     * <p>
     * ⚠️ 响应体只给通用文案：SQL 原文、表名、列名、连接串一律只进日志。
     */
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Result<Void>> handleDataAccess(DataAccessException e) {
        log.error("数据库访问异常（SQL/连接/超时等），对外只返回通用错误", e);
        return json(HttpStatus.INTERNAL_SERVER_ERROR, Result.fail(ErrorCode.SYSTEM_ERROR));
    }

    /**
     * 唯一约束冲突 → 40902。
     * <p>
     * <b>为什么需要这层兜底</b>：业务代码里的「唯一性检查」通常查的是「未逻辑删除」的记录
     * （MyBatis-Plus 会自动加 {@code deleted = 0}），但数据库的 UNIQUE 索引<b>不管逻辑删除</b>。
     * 所以「先逻辑删掉、再用同名重建」这种场景会绕过业务检查，直接撞到索引上。
     * <p>
     * 另外，业务检查在并发下必然有竞态窗口，只有数据库约束是最终防线。
     * 各 Service 保留业务级检查是为了给出更友好的提示，这里是兜底。
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<Result<Void>> handleDuplicateKey(DuplicateKeyException e) {
        log.warn("唯一约束冲突：{}", e.getMessage());
        return json(HttpStatus.CONFLICT, Result.fail(ErrorCode.STATUS_CONFLICT, "数据已存在，请检查是否有重复"));
    }

    /**
     * 数据库完整性约束异常（外键约束、非空约束、字段超长等除 DuplicateKey 之外的异常） → 40903。
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Result<Void>> handleDataIntegrityViolation(DataIntegrityViolationException e) {
        log.warn("数据库完整性约束冲突：{}", e.getMessage());
        return json(HttpStatus.CONFLICT,
                Result.fail(ErrorCode.DATA_INTEGRITY_VIOLATION, "数据完整性约束异常，请检查关联数据是否有效"));
    }

    /**
     * 账号密码错误 → 40101。
     */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Result<Void>> handleBadCredentials(BadCredentialsException e) {
        log.warn("登录失败：用户名或密码错误");
        return json(HttpStatus.UNAUTHORIZED, Result.fail(ErrorCode.UNAUTHORIZED, "用户名或密码错误"));
    }

    /** 账号被禁用 → 40303 */
    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<Result<Void>> handleDisabled(DisabledException e) {
        log.warn("登录失败：账号已被禁用");
        return json(HttpStatus.FORBIDDEN, Result.fail(ErrorCode.ACCOUNT_DISABLED));
    }

    /** 账号已被临时锁定 → 42902 */
    @ExceptionHandler(LockedException.class)
    public ResponseEntity<Result<Void>> handleLocked(LockedException e) {
        log.warn("登录失败：账号已被临时锁定");
        return json(HttpStatus.TOO_MANY_REQUESTS, Result.fail(ErrorCode.LOGIN_TOO_MANY_ATTEMPTS));
    }

    /** 账号已过期 → 40303 */
    @ExceptionHandler(AccountExpiredException.class)
    public ResponseEntity<Result<Void>> handleAccountExpired(AccountExpiredException e) {
        log.warn("登录失败：账号已过期");
        return json(HttpStatus.FORBIDDEN, Result.fail(ErrorCode.ACCOUNT_DISABLED, "账号已过期，请联系管理员"));
    }

    /** 凭证已过期 → 40101 */
    @ExceptionHandler(CredentialsExpiredException.class)
    public ResponseEntity<Result<Void>> handleCredentialsExpired(CredentialsExpiredException e) {
        log.warn("登录失败：凭证已过期");
        return json(HttpStatus.UNAUTHORIZED, Result.fail(ErrorCode.UNAUTHORIZED, "凭证已过期，请重新登录"));
    }

    /**
     * 方法级权限校验失败（{@code @PreAuthorize}）→ 40301。
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleAccessDenied(AccessDeniedException e, HttpServletRequest request) {
        String method = request.getMethod();
        String uri = request.getRequestURI();

        log.warn("越权访问被拒绝（方法级 @PreAuthorize）：{} {}", method, uri);
        auditService.recordFailure(AuditConstants.ACTION_ACCESS_DENIED,
                AuditConstants.RESOURCE_API, uri,
                Map.of("method", method, "reason", "方法级权限不足"));

        return json(HttpStatus.FORBIDDEN, Result.fail(ErrorCode.FORBIDDEN));
    }

    /** 参数校验失败（JSON Body） → 40001 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleValid(MethodArgumentNotValidException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String detail = fieldError == null ? null : fieldError.getDefaultMessage();
        String message = StringUtils.hasText(detail) ? detail : ErrorCode.PARAM_INVALID.getMessage();
        return json(HttpStatus.BAD_REQUEST, Result.fail(ErrorCode.PARAM_INVALID, message));
    }

    /** 参数校验失败（表单绑定） → 40001 */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<Void>> handleBind(BindException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String detail = fieldError == null ? null : fieldError.getDefaultMessage();
        String message = StringUtils.hasText(detail) ? detail : ErrorCode.PARAM_INVALID.getMessage();
        return json(HttpStatus.BAD_REQUEST, Result.fail(ErrorCode.PARAM_INVALID, message));
    }

    /** 路径变量 / 查询参数约束校验失败 → 40001 */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Void>> handleConstraintViolation(ConstraintViolationException e) {
        String detail = e.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
        String message = StringUtils.hasText(detail) ? detail : ErrorCode.PARAM_INVALID.getMessage();
        return json(HttpStatus.BAD_REQUEST, Result.fail(ErrorCode.PARAM_INVALID, message));
    }

    /** 缺少必需的请求头（@RequestHeader） → 40001 */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Result<Void>> handleMissingHeader(MissingRequestHeaderException e) {
        log.warn("缺少必要请求头：{}", e.getHeaderName());
        return json(HttpStatus.BAD_REQUEST,
                Result.fail(ErrorCode.PARAM_INVALID, "缺少必要的请求头：" + e.getHeaderName()));
    }

    /** 请求参数绑定异常（Cookie、Session 等） → 40001 */
    @ExceptionHandler(ServletRequestBindingException.class)
    public ResponseEntity<Result<Void>> handleServletRequestBinding(ServletRequestBindingException e) {
        log.warn("请求绑定异常：{}", e.getMessage());
        return json(HttpStatus.BAD_REQUEST,
                Result.fail(ErrorCode.PARAM_INVALID, "请求参数绑定异常，请检查请求内容"));
    }

    /**
     * 路径不存在 → 404。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Result<Void>> handleNoResource(NoResourceFoundException e) {
        return json(HttpStatus.NOT_FOUND, Result.fail(ErrorCode.RESOURCE_NOT_FOUND));
    }

    /**
     * 路径存在但请求方法不对 → 405。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e,
                                                                 HttpServletRequest request) {
        log.warn("请求方法不支持：{} {}，该路径支持 {}",
                request.getMethod(), request.getRequestURI(), e.getSupportedHttpMethods());
        return json(HttpStatus.METHOD_NOT_ALLOWED, Result.fail(ErrorCode.METHOD_NOT_ALLOWED));
    }

    /**
     * 请求的 Content-Type 不支持 → 41501。
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e) {
        log.warn("媒体类型不支持：{}", e.getContentType());
        String msg = e.getContentType() != null
                ? "不支持的请求格式：" + e.getContentType()
                : ErrorCode.MEDIA_TYPE_UNSUPPORTED.getMessage();
        return json(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                Result.fail(ErrorCode.MEDIA_TYPE_UNSUPPORTED, msg));
    }

    /**
     * 客户端 Accept 无法协商 → 406。
     */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Result<Void>> handleMediaTypeNotAcceptable(HttpMediaTypeNotAcceptableException e) {
        log.warn("媒体类型不可接受：{}", e.getMessage());
        return json(HttpStatus.NOT_ACCEPTABLE,
                Result.fail(ErrorCode.PARAM_INVALID, "无法提供客户端要求的响应格式"));
    }

    /**
     * 上传文件超过大小上限 → 413。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Result<Void>> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("上传文件超过大小上限：{}", e.getMessage());
        return json(HttpStatus.PAYLOAD_TOO_LARGE, Result.fail(ErrorCode.FILE_TOO_LARGE));
    }

    /**
     * Multipart 上传解析异常（除 MaxUploadSizeExceededException 外的解析失败） → 40002。
     */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Result<Void>> handleMultipartException(MultipartException e) {
        log.warn("文件上传解析异常：{}", e.getMessage());
        return json(HttpStatus.BAD_REQUEST, Result.fail(ErrorCode.REQUEST_MALFORMED, "文件上传解析失败，请检查请求格式"));
    }

    /**
     * multipart 请求缺少必需的 part（比如上传接口没带 {@code file} 字段）→ 400。
     */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Result<Void>> handleMissingPart(MissingServletRequestPartException e) {
        return json(HttpStatus.BAD_REQUEST,
                Result.fail(ErrorCode.PARAM_INVALID, "缺少必要的上传字段：" + e.getRequestPartName()));
    }

    /** 请求体格式错误 / JSON 解析失败 → 40002 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleNotReadable(HttpMessageNotReadableException e) {
        return json(HttpStatus.BAD_REQUEST, Result.fail(ErrorCode.REQUEST_MALFORMED));
    }

    /** 路径变量 / 查询参数类型不匹配 → 40001 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return json(HttpStatus.BAD_REQUEST,
                Result.fail(ErrorCode.PARAM_INVALID, "参数 " + e.getName() + " 类型不正确"));
    }

    /** 缺少必需的查询参数 → 40001 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Result<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        return json(HttpStatus.BAD_REQUEST,
                Result.fail(ErrorCode.PARAM_INVALID, "缺少必要参数：" + e.getParameterName()));
    }

    /**
     * 邮件发送服务异常 → 50301。
     */
    @ExceptionHandler(MailException.class)
    public ResponseEntity<Result<Void>> handleMailException(MailException e) {
        log.error("邮件服务发送异常：{}", e.getMessage(), e);
        return json(HttpStatus.SERVICE_UNAVAILABLE, Result.fail(ErrorCode.EMAIL_SEND_FAILED));
    }

    /**
     * 客户端在响应写完之前断开了连接 —— <b>这不是服务端的错误</b>，只记 DEBUG。
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleClientDisconnect(AsyncRequestNotUsableException e,
                                       HttpServletRequest request) {
        log.debug("客户端提前断开了连接（响应未写完）：{} {}",
                request.getMethod(), request.getServletPath());
    }

    /**
     * 兜底未处理异常。
     * <p>
     * ⚠️ <b>响应一旦提交（committed），就绝不能再写响应体</b>。SSE / 流式接口开始推送后响应即已提交，
     * 此时客户端断开，容器会把底层的裸 IOException 直接抛到 MVC。
     * 若仍按常规返回 Result，会触发 HttpMessageNotWritableException 二次抛错。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleOther(Exception e, HttpServletRequest request,
                                                    HttpServletResponse response) {
        if (response.isCommitted()) {
            log.debug("响应已提交，跳过异常响应体（客户端多半已断开）：{} {}",
                    request.getMethod(), request.getServletPath(), e);
            return null;
        }
        log.error("未处理异常", e);
        return json(HttpStatus.INTERNAL_SERVER_ERROR, Result.fail(ErrorCode.SYSTEM_ERROR));
    }
}
