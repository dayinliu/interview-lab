package com.interviewlab.gateway.filter;

import com.interviewlab.common.security.JwtTokenUtil;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.gateway.security.TokenBlacklistChecker;
import com.interviewlab.gateway.web.GatewayJsonResponses;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * JWT 认证全局过滤器（02 §3.2 / §4 / 05 §2 访问控制矩阵）：
 *
 * <ul>
 *   <li>显式拒绝 {@code /internal/**}（无路由 + 过滤器双保险），绝不透传下游；</li>
 *   <li>匿名白名单：登录/注册/刷新/微信系列、匿名只读题库接口（列表/搜索/岗位/分类/
 *       知识点树/路线/题单）、健康探针与 v3/api-docs；</li>
 *   <li><b>题目详情 {@code GET /api/bank/questions/{id}} 必须登录</b>：游客 403 B2101（引导登录，
 *       1.0「游客白嫖防线」决策）；{@code questions/random} 等其余受保护路径走通用 401；</li>
 *   <li>受保护路径校验 Bearer Access Token：缺失/过期/签名非法/黑名单/必填 claim
 *       （uid、role）缺失 → 401 G0201；Refresh Token 不能当 Access 用；</li>
 *   <li>转发前<b>先清除客户端伪造的 X-User-Id/X-User-Name/X-User-Role 与
 *       X-Gateway-External 头，再写入真实值并统一注入 {@code X-Gateway-External: 1}</b>
 *       （防头伪造 + 下游 internal 纵深防御标记）；匿名/白名单/OPTIONS 转发同样处理。</li>
 * </ul>
 */
@Component
public class JwtAuthGlobalFilter implements GlobalFilter, Ordered {

    public static final int ORDER = -200;
    public static final String ATTR_PRINCIPAL = "v2.principal";

    private static final Logger log = LoggerFactory.getLogger(JwtAuthGlobalFilter.class);

    /** /internal/** 与 /api/{svc}/internal/**：网关永不路由（02 §3.2 禁止项，rev-sec R1 扩展）。 */
    private static final Pattern INTERNAL_PATH = Pattern.compile("^(/internal|/api/[^/]+/internal)(/.*)?$");
    /** 题目详情：/api/bank/questions/{id}（单段 id，兼容可选尾斜杠）。 */
    private static final Pattern BANK_QUESTION_DETAIL = Pattern.compile("^/api/bank/questions/([^/]+)/?$");
    /** 匿名 GET 单段子资源：路线/题单详情。 */
    private static final Pattern ANON_GET_ONE_SEGMENT = Pattern.compile("^/api/bank/(routes|collections)/[^/]+$");
    /** 匿名 GET 服务健康探针与文档。 */
    private static final Pattern ANON_GET_SERVICE_META = Pattern.compile("^/api/[^/]+/(actuator/health|v3/api-docs)$");

    /** 匿名 GET 精确路径（05 §2 匿名档：只读题库浏览）。 */
    private static final Set<String> ANON_GET_EXACT = Set.of(
            "/api/user/auth/wechat/config",
            "/api/user/auth/wechat/status",
            "/api/bank/positions",
            "/api/bank/categories",
            "/api/bank/knowledge/tree",
            "/api/bank/questions",
            "/api/bank/search",
            "/api/bank/routes",
            "/api/bank/collections",
            "/actuator/health");

    /** 匿名 POST 精确路径（认证/刷新/微信扫码系列）。 */
    private static final Set<String> ANON_POST_EXACT = Set.of(
            "/api/user/auth/register",
            "/api/user/auth/login",
            "/api/user/auth/refresh",
            "/api/user/auth/wechat/qrcode",
            "/api/user/auth/wechat/mock/confirm");

    /** 客户端可伪造、必须清除后由网关写入真实值的透传头。 */
    private static final Set<String> FORGED_HEADERS =
            Set.of(UserContextFilterHeaders.X_USER_ID, UserContextFilterHeaders.X_USER_NAME,
                    UserContextFilterHeaders.X_USER_ROLE);

    private final JwtTokenUtil jwtTokenUtil;
    private final TokenBlacklistChecker blacklistChecker;
    private final GatewayJsonResponses responses;

    public JwtAuthGlobalFilter(JwtTokenUtil jwtTokenUtil,
                               TokenBlacklistChecker blacklistChecker,
                               GatewayJsonResponses responses) {
        this.jwtTokenUtil = jwtTokenUtil;
        this.blacklistChecker = blacklistChecker;
        this.responses = responses;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        // 0) 原始路径护栏（rev-sec R1 Blocking #1）：raw 路径含 //、/./、/../、尾部/.、/..、
        //    ;、\、% 一律 400 G0101，绝不透传下游（防 %61dmin、//admin 等规范化绕过角色门禁）
        String rawPath = exchange.getRequest().getURI().getRawPath();
        if (RequestPathGuard.isMalformed(rawPath)) {
            log.warn("[JwtAuth] 拒绝含危险序列的原始路径: {}", rawPath);
            return responses.write(exchange, HttpStatus.BAD_REQUEST, ErrorCode.G0101);
        }
        String path = exchange.getRequest().getPath().value();
        HttpMethod method = exchange.getRequest().getMethod();

        // 1) /internal/** 与 /api/{svc}/internal/**：显式拒绝，绝不透传下游（应用层无此路由，双层 404）
        if (INTERNAL_PATH.matcher(path).matches()) {
            log.warn("[JwtAuth] 拒绝 /internal 请求经网关透传: {}", path);
            return responses.write(exchange, HttpStatus.NOT_FOUND, ErrorCode.G5301);
        }

        // 2) CORS 预检放行（仍剥离伪造头 + 注入网关标记）
        if (HttpMethod.OPTIONS.equals(method)) {
            return chain.filter(prepareForward(exchange));
        }

        // 3) 匿名白名单放行（仍剥离伪造头 + 注入网关标记）
        if (isWhitelisted(method, path)) {
            return chain.filter(prepareForward(exchange));
        }

        // 4) 无 Bearer：题目详情走 403 B2101（引导登录），其余 401 G0201
        String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(authorization) || !authorization.startsWith("Bearer ")) {
            if (isAnonymousBlockedDetail(method, path)) {
                return responses.write(exchange, HttpStatus.FORBIDDEN, ErrorCode.B2101);
            }
            return responses.write(exchange, HttpStatus.UNAUTHORIZED, ErrorCode.G0201);
        }
        String token = authorization.substring("Bearer ".length()).trim();

        // 5) 验签/过期/格式 → 401 G0201
        Claims claims;
        try {
            claims = jwtTokenUtil.parse(token);
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("[JwtAuth] Token 校验失败: {}", e.getClass().getSimpleName());
            return responses.write(exchange, HttpStatus.UNAUTHORIZED, ErrorCode.G0201);
        }

        // 6) Refresh Token 不能当 Access 用
        if (jwtTokenUtil.isRefreshToken(claims)) {
            return responses.write(exchange, HttpStatus.UNAUTHORIZED, ErrorCode.G0201);
        }

        // 6.5) 必填 claim 校验（rev-sec R1）：uid/role 缺失的 Token 不予采信
        UserPrincipal principal = jwtTokenUtil.toPrincipal(claims);
        if (principal.userId() == null || !StringUtils.hasText(principal.role())) {
            log.warn("[JwtAuth] Token 缺失必填 claim(uid/role)，拒绝采信");
            return responses.write(exchange, HttpStatus.UNAUTHORIZED, ErrorCode.G0201);
        }

        // 7) 黑名单（logout jti）
        String jti = jwtTokenUtil.jtiOf(claims);
        return blacklistChecker.isBlacklisted(jti)
                .flatMap(blacklisted -> blacklisted
                        ? responses.write(exchange, HttpStatus.UNAUTHORIZED, ErrorCode.G0201)
                        : proceed(exchange, chain, principal));
    }

    private boolean isWhitelisted(HttpMethod method, String path) {
        if (HttpMethod.GET.equals(method)) {
            if (ANON_GET_EXACT.contains(path) || ANON_GET_SERVICE_META.matcher(path).matches()) {
                return true;
            }
            return ANON_GET_ONE_SEGMENT.matcher(path).matches();
        }
        if (HttpMethod.POST.equals(method)) {
            return ANON_POST_EXACT.contains(path);
        }
        return false;
    }

    /** 游客访问题目详情（含 {id} 任意单段，排除 random——random 属通用 401 语义）。 */
    private boolean isAnonymousBlockedDetail(HttpMethod method, String path) {
        if (!HttpMethod.GET.equals(method)) {
            return false;
        }
        java.util.regex.Matcher m = BANK_QUESTION_DETAIL.matcher(path);
        return m.matches() && !"random".equals(m.group(1));
    }

    /**
     * 转发前统一处理（匿名/OPTIONS/白名单路径）：剥离客户端伪造的透传头，并
     * 先清后写 {@code X-Gateway-External: 1}（rev-sec R1 Blocking #2：下游 internal
     * 边界纵深防御标记——网关转发的请求绝不允许伪装成服务间直连）。
     */
    private ServerWebExchange prepareForward(ServerWebExchange exchange) {
        return exchange.mutate()
                .request(r -> r.headers(h -> {
                    FORGED_HEADERS.forEach(h::remove);
                    h.remove(UserContextFilterHeaders.X_GATEWAY_EXTERNAL);
                    h.set(UserContextFilterHeaders.X_GATEWAY_EXTERNAL, "1");
                }))
                .build();
    }

    /** 认证通过：写入真实解析值（set 先清后写，天然覆盖伪造值）+ 网关标记。 */
    private Mono<Void> proceed(ServerWebExchange exchange, GatewayFilterChain chain, UserPrincipal principal) {
        exchange.getAttributes().put(ATTR_PRINCIPAL, principal);
        ServerWebExchange mutated = exchange.mutate()
                .request(r -> r.headers(h -> {
                    FORGED_HEADERS.forEach(h::remove);
                    if (principal.userId() != null) {
                        h.set(UserContextFilterHeaders.X_USER_ID, String.valueOf(principal.userId()));
                    }
                    if (principal.username() != null) {
                        h.set(UserContextFilterHeaders.X_USER_NAME, principal.username());
                    }
                    if (principal.role() != null) {
                        h.set(UserContextFilterHeaders.X_USER_ROLE, principal.role());
                    }
                    h.remove(UserContextFilterHeaders.X_GATEWAY_EXTERNAL);
                    h.set(UserContextFilterHeaders.X_GATEWAY_EXTERNAL, "1");
                }))
                .build();
        return chain.filter(mutated);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    /** 透传头常量（与 common-security UserContextFilter/InternalAccessFilter 一致）。 */
    static final class UserContextFilterHeaders {
        static final String X_USER_ID = "X-User-Id";
        static final String X_USER_NAME = "X-User-Name";
        static final String X_USER_ROLE = "X-User-Role";
        static final String X_GATEWAY_EXTERNAL = "X-Gateway-External";

        private UserContextFilterHeaders() {
        }
    }
}
