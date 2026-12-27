package com.interviewlab.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import com.interviewlab.common.web.TraceIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * internal 边界过滤器（Servlet 条件装配，02 §6，rev-sec R1 加固）：
 *
 * <ol>
 *   <li><b>原始 URI 危险序列护栏</b>：{@code request.getRequestURI()} 若含 {@code //}、
 *       {@code /./}、{@code /../}、末尾 {@code /.}/{@code /..}、分号 {@code ;} 或百分号编码
 *       {@code %}（如 {@code %69nternal} 解码后为 internal）——一律 403 O2101，
 *       防容器规范化绕过 internal 前缀匹配；</li>
 *   <li><b>internal 边界匹配</b>：对规范化后的 {@code servletPath} / {@code requestURI}
 *       匹配 {@code ^/internal(/.*)?$}（兼容无尾斜杠 {@code /internal}），凡携带外网转发
 *       特征头（{@code X-Forwarded-For}、{@code X-Gateway-External}、{@code X-Forwarded-Host}、
 *       {@code X-Forwarded-Proto}）一律拒绝 403 O2101——服务间 Feign 直连不携带这些头，
 *       携带即视为绕过网关的外网请求。</li>
 * </ol>
 *
 * <p>硬边界仍是「服务端口不映射宿主机」（compose 内网），本过滤器为纵深防御。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class InternalAccessFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(InternalAccessFilter.class);

    /** 外网转发特征头（小写）。 */
    public static final Set<String> EXTERNAL_FORWARD_HEADERS = Set.of(
            "x-forwarded-for", "x-forwarded-host", "x-forwarded-proto", "x-gateway-external");

    /** internal 边界：/internal 与 /internal/**（兼容无尾斜杠）。 */
    public static final Pattern INTERNAL_PATH = Pattern.compile("^/internal(/.*)?$");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String rawUri = request.getRequestURI();
        // 1) 原始 URI 危险序列护栏：任何路径命中即 403（防 % 编码 / 点段 / 双斜杠绕过）
        if (isMalformedRawPath(rawUri)) {
            log.warn("[Internal] 拒绝含危险序列的请求: uri={}", rawUri);
            writeReject(response);
            return;
        }
        // 2) internal 边界：servletPath / requestURI 双通道匹配（容器映射差异兜底）
        if (!INTERNAL_PATH.matcher(rawUri).matches()
                && !INTERNAL_PATH.matcher(request.getServletPath()).matches()) {
            filterChain.doFilter(request, response);
            return;
        }
        // 3) /internal 请求携带外网转发特征头 → 403
        String hit = firstExternalHeader(request);
        if (hit != null) {
            log.warn("[Internal] 拒绝外网特征 /internal 请求: path={}, 特征头={}", rawUri, hit);
            writeReject(response);
            return;
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 原始路径危险序列检查（与网关 RequestPathGuard 同规则，模块间各自实现零依赖）：
     * {@code //}、{@code /./}、{@code /../}、末尾 {@code /.}/{@code /..}、{@code ;}、{@code \}、{@code %}。
     */
    private static boolean isMalformedRawPath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return true;
        }
        return rawPath.contains("//")
                || rawPath.contains("/./")
                || rawPath.contains("/../")
                || rawPath.endsWith("/.")
                || rawPath.endsWith("/..")
                || rawPath.indexOf(';') >= 0
                || rawPath.indexOf('\\') >= 0
                || rawPath.indexOf('%') >= 0;
    }

    private static String firstExternalHeader(HttpServletRequest request) {
        for (String header : EXTERNAL_FORWARD_HEADERS) {
            if (request.getHeader(header) != null) {
                return header;
            }
        }
        return null;
    }

    private void writeReject(HttpServletResponse response) throws IOException {
        response.setStatus(ErrorCode.O2101.getHttpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        byte[] body = objectMapper.writeValueAsBytes(Result.fail(ErrorCode.O2101));
        response.getOutputStream().write(body);
    }
}
