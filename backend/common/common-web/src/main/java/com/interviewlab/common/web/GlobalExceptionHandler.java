package com.interviewlab.common.web;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

/**
 * 全局异常处理（Servlet 专属，经 SERVLET 条件装配）。
 *
 * <p>全部返回语义化 HTTP 状态码 + 统一 envelope（03 §3，禁止 200 假成功）：
 * {@link BizException} → 注册码对应状态（限流类 x51x 统一追加 {@code Retry-After}
 * 响应头，rev-arch R1 F-ARCH-02b，与网关 Sentinel 429 响应头语义对齐）；
 * Bean Validation → 400 G0101 + 字段错误数组；JSON 解析失败 → 400 G0102；
 * 兜底 {@link Exception} → 500 G9901（不泄露堆栈）。</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 限流响应 Retry-After 默认秒数（固定窗口按分钟计，未显式携带时按 60 取整）。 */
    static final long DEFAULT_RETRY_AFTER_SECONDS = 60;

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Result<Object>> handleBiz(BizException e) {
        log.warn("[BizException] code={}, msg={}", e.getErrorCode().getCode(), e.getMessage());
        ErrorCode code = e.getErrorCode();
        if (code.isRateLimitClass()) {
            // x51x 限流码统一带 Retry-After（显式携带优先，否则默认 60）
            long retryAfter = e.getRetryAfterSeconds() != null
                    ? e.getRetryAfterSeconds() : DEFAULT_RETRY_AFTER_SECONDS;
            return ResponseEntity.status(code.getHttpStatus())
                    .header(org.springframework.http.HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter))
                    .body(Result.fail(code, e.getMessage(), null));
        }
        return build(code, e.getMessage(), null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<List<FieldErrorItem>>> handleValidation(MethodArgumentNotValidException e) {
        return fieldErrors(e.getBindingResult(), "[Validation]");
    }

    /**
     * 表单/查询参数绑定（@ModelAttribute + @Valid，如 A12 分页 PageReq）校验失败
     * → 400 G0101 + 字段错误数组（rev-arch R1 F-ARCH-03：@Valid 分页校验生效）。
     * {@link MethodArgumentNotValidException} 是其子类，由上方更具体的处理器优先接住。
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<List<FieldErrorItem>>> handleBind(BindException e) {
        return fieldErrors(e.getBindingResult(), "[Bind]");
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<List<FieldErrorItem>>> handleConstraint(ConstraintViolationException e) {
        List<FieldErrorItem> errors = e.getConstraintViolations().stream()
                .map(v -> new FieldErrorItem(lastPathSegment(v), v.getMessage()))
                .toList();
        log.warn("[Constraint] G0101 违规 {} 项: {}", errors.size(), errors);
        return build(ErrorCode.G0101, ErrorCode.G0101.getDefaultMessage(), errors);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Object>> handleUnreadable(HttpMessageNotReadableException e) {
        log.warn("[HttpMessageNotReadable] G0102: {}", e.getMessage());
        return build(ErrorCode.G0102, ErrorCode.G0102.getDefaultMessage(), null);
    }

    /** 缺少必填请求参数 → 400 G0101（rev-qual R1：消除误入兜底 500 的假告警）。 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Result<Object>> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("[MissingParam] G0101: {}", e.getMessage());
        return build(ErrorCode.G0101, ErrorCode.G0101.getDefaultMessage(), null);
    }

    /** 请求参数类型不匹配（如 ?page=abc）→ 400 G0101。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<Object>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("[TypeMismatch] G0101: {}", e.getMessage());
        return build(ErrorCode.G0101, ErrorCode.G0101.getDefaultMessage(), null);
    }

    /**
     * 静态资源/路径不存在 → <b>HTTP 404</b>（rev-qual R1：复用 {@link ErrorCode#G5301} 信封码
     * 避免改动冻结的 03 §3.4 注册表；显式 404 状态消除监控 500 假告警）。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Result<Object>> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Result.fail(ErrorCode.G5301, ErrorCode.G5301.getDefaultMessage(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Object>> handleUnknown(Exception e, HandlerMethod handler) {
        // 系统内部错误：必须带 traceId 记录 ERROR（03 §5），响应不泄露堆栈
        log.error("[Unhandled] traceId={} handler={} msg={}",
                MDC.get(TraceIdFilter.MDC_TRACE_ID),
                handler != null ? handler.getBeanType().getSimpleName() : "?",
                e.getMessage(), e);
        return build(ErrorCode.G9901, ErrorCode.G9901.getDefaultMessage(), null);
    }

    private static ResponseEntity<Result<List<FieldErrorItem>>> fieldErrors(
            org.springframework.validation.BindingResult bindingResult, String logTag) {
        List<FieldErrorItem> errors = bindingResult.getFieldErrors().stream()
                .map(fe -> new FieldErrorItem(fe.getField(), fe.getDefaultMessage()))
                .toList();
        log.warn("{} G0101 字段错误 {} 项: {}", logTag, errors.size(), errors);
        return build(ErrorCode.G0101, ErrorCode.G0101.getDefaultMessage(), errors);
    }

    private static String lastPathSegment(ConstraintViolation<?> v) {
        String path = v.getPropertyPath() != null ? v.getPropertyPath().toString() : "";
        int idx = path.lastIndexOf('.');
        return idx >= 0 ? path.substring(idx + 1) : path;
    }

    private static <T> ResponseEntity<Result<T>> build(ErrorCode code, String message, T data) {
        return ResponseEntity.status(code.getHttpStatus()).body(Result.fail(code, message, data));
    }
}
