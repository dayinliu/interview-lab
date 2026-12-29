package com.interviewlab.common.web;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 全局异常处理（Servlet）：异常类型 → 语义化 HTTP 状态 + 注册码映射；
 * G9901 兜底不泄露内部堆栈信息。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    /** BizException → 注册码对应语义 HTTP 状态（03 §3.3）。 */
    @Test
    void should_map_biz_exception_to_registered_http_status() {
        ResponseEntity<Result<Object>> resp = handler.handleBiz(new BizException(ErrorCode.B2101));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(resp.getBody().getCode()).isEqualTo("B2101");
        assertThat(resp.getBody().getMessage()).isEqualTo("请先登录后查看题目详情");
    }

    // ---- 限流 x51x 统一 Retry-After（rev-arch R1 F-ARCH-02b） ----

    /** U5101 → 429 + Retry-After 默认 60（未显式携带时按码默认）。 */
    @Test
    void should_add_default_retry_after_header_for_rate_limit_codes() {
        ResponseEntity<Result<Object>> resp = handler.handleBiz(new BizException(ErrorCode.U5101));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(resp.getBody().getCode()).isEqualTo("U5101");
        assertThat(resp.getHeaders().getFirst("Retry-After")).isEqualTo("60");
    }

    /** G5101/A5102 同属 x51x：默认 Retry-After 一致（与网关 Sentinel 429 响应头语义对齐）。 */
    @Test
    void should_add_retry_after_for_gateway_and_ai_rate_limit_codes() {
        assertThat(handler.handleBiz(new BizException(ErrorCode.G5101))
                .getHeaders().getFirst("Retry-After")).isEqualTo("60");
        assertThat(handler.handleBiz(new BizException(ErrorCode.A5102))
                .getHeaders().getFirst("Retry-After")).isEqualTo("60");
    }

    /** 显式携带 retryAfterSeconds 时优先于默认值。 */
    @Test
    void should_honor_explicit_retry_after_seconds() {
        ResponseEntity<Result<Object>> resp = handler.handleBiz(
                new BizException(ErrorCode.U5101, "操作过于频繁", 30L));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(resp.getHeaders().getFirst("Retry-After")).isEqualTo("30");
    }

    /** 非 x51x 码（如 A5201 上游不可用、G5301 降级）不追加 Retry-After。 */
    @Test
    void should_not_add_retry_after_for_non_rate_limit_codes() {
        ResponseEntity<Result<Object>> resp = handler.handleBiz(new BizException(ErrorCode.G5301));
        assertThat(resp.getHeaders().getFirst("Retry-After")).isNull();
    }

    // ---- 表单/查询参数绑定校验（rev-arch R1 F-ARCH-03：@Valid PageReq 生效路径） ----

    /** @ModelAttribute + @Valid 校验失败（BindException，MethodArgumentNotValidException 的父类）→ 400 G0101 + 字段数组。 */
    @Test
    void should_map_bind_exception_to_g0101_with_field_errors() {
        BeanPropertyBindingResult bindingResult =
                new BeanPropertyBindingResult(new PageReq(0, 500), "pageReq");
        jakarta.validation.Validator validator;
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
        for (var violation : validator.validate(bindingResult.getTarget())) {
            bindingResult.addError(new FieldError(
                    bindingResult.getObjectName(), violation.getPropertyPath().toString(),
                    violation.getMessage()));
        }
        assertThat(bindingResult.getFieldErrorCount()).isPositive();

        ResponseEntity<Result<List<FieldErrorItem>>> resp =
                handler.handleBind(new org.springframework.validation.BindException(bindingResult));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody().getCode()).isEqualTo("G0101");
        assertThat(resp.getBody().getData()).extracting(FieldErrorItem::field)
                .contains("page", "size");
    }

    @Test
    void should_map_4xx_conflict_biz_exception_to_409() {
        ResponseEntity<Result<Object>> resp = handler.handleBiz(new BizException(ErrorCode.L4101));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(resp.getBody().getCode()).isEqualTo("L4101");
    }

    /** MethodArgumentNotValidException → 400 G0101 + 字段错误数组。 */
    @Test
    void should_map_validation_failure_to_g0101_with_field_errors() throws Exception {
        MethodParameter param = sampleMethodParameter();
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "req");
        bindingResult.addError(new FieldError("req", "size", "最大 100"));
        ResponseEntity<Result<List<FieldErrorItem>>> resp =
                handler.handleValidation(new MethodArgumentNotValidException(param, bindingResult));

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody().getCode()).isEqualTo("G0101");
        assertThat(resp.getBody().getData()).hasSize(1);
        assertThat(resp.getBody().getData().get(0).field()).isEqualTo("size");
        assertThat(resp.getBody().getData().get(0).msg()).isEqualTo("最大 100");
    }

    /** ConstraintViolationException（非 Bean 形参校验）→ 400 G0101。 */
    @Test
    void should_map_constraint_violation_to_g0101() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            Set<ConstraintViolation<SampleForm>> violations = validator.validate(new SampleForm());
            assertThat(violations).isNotEmpty();

            ResponseEntity<Result<List<FieldErrorItem>>> resp =
                    handler.handleConstraint(new ConstraintViolationException(violations));
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(resp.getBody().getCode()).isEqualTo("G0101");
            assertThat(resp.getBody().getData()).extracting(FieldErrorItem::field).containsExactly("name");
        }
    }

    /** HttpMessageNotReadableException → 400 G0102。 */
    @Test
    void should_map_unreadable_body_to_g0102() {
        ResponseEntity<Result<Object>> resp = handler.handleUnreadable(
                new HttpMessageNotReadableException("boom", new StubHttpInputMessage()));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody().getCode()).isEqualTo("G0102");
    }

    /** Exception 兜底 → 500 G9901，不泄露堆栈/内部信息。 */
    @Test
    void should_map_unknown_exception_to_g9901_without_stack_leak() {
        ResponseEntity<Result<Object>> resp =
                handler.handleUnknown(new RuntimeException("secret-internal-detail: jdbc:mysql://..."), null);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(resp.getBody().getCode()).isEqualTo("G9901");
        assertThat(resp.getBody().getMessage()).isEqualTo("系统开小差了");
        assertThat(resp.getBody().getMessage()).doesNotContain("secret");
        assertThat(resp.getBody().getMessage()).doesNotContain("jdbc");
    }

    /** 静态资源/路径不存在 → HTTP 404 + G5301 信封（rev-qual R1：消除 500 假告警）。 */
    @Test
    void should_map_missing_resource_to_404_envelope() {
        ResponseEntity<Result<Object>> resp = handler.handleNoResource(
                new org.springframework.web.servlet.resource.NoResourceFoundException(
                        org.springframework.http.HttpMethod.GET, "/favicon.ico"));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(resp.getBody().getCode()).isEqualTo("G5301");
        assertThat(resp.getBody().getMessage()).doesNotContain("favicon");
    }

    /** 缺少必填请求参数 → 400 G0101（rev-qual R1：不再落入兜底 500）。 */
    @Test
    void should_map_missing_request_parameter_to_400_g0101() {
        ResponseEntity<Result<Object>> resp = handler.handleMissingParam(
                new org.springframework.web.bind.MissingServletRequestParameterException(
                        "page", "int"));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody().getCode()).isEqualTo("G0101");
    }

    /** 请求参数类型不匹配 → 400 G0101（rev-qual R1）。 */
    @Test
    void should_map_type_mismatch_parameter_to_400_g0101() throws Exception {
        ResponseEntity<Result<Object>> resp = handler.handleTypeMismatch(
                new org.springframework.web.method.annotation.MethodArgumentTypeMismatchException(
                        "abc", Integer.class, "page", sampleMethodParameter(), null));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody().getCode()).isEqualTo("G0101");
        assertThat(resp.getBody().getMessage()).doesNotContain("abc");
    }

    private static MethodParameter sampleMethodParameter() throws NoSuchMethodException {
        Method m = GlobalExceptionHandlerTest.class.getDeclaredMethod("sampleHandler", String.class);
        return new MethodParameter(m, 0);
    }

    @SuppressWarnings("unused")
    private void sampleHandler(String body) {
    }

    /** 供 hibernate-validator 产生真实 ConstraintViolation。 */
    @SuppressWarnings("unused")
    static class SampleForm {
        @NotBlank(message = "名称不能为空")
        private final String name = "";
    }

    private static final class StubHttpInputMessage implements org.springframework.http.HttpInputMessage {
        @Override
        public java.io.InputStream getBody() {
            return InputStream.nullInputStream();
        }

        @Override
        public org.springframework.http.HttpHeaders getHeaders() {
            return new org.springframework.http.HttpHeaders();
        }
    }
}
