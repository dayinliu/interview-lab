package com.interviewlab.gateway.filter;

/**
 * 原始请求路径护栏（rev-sec R1 Blocking #1，防路径规范化/编码绕过）：
 *
 * <p>在鉴权与路由判定<b>之前</b>，对请求 URI 的 raw path（未解码形态，
 * {@code exchange.getRequest().getURI().getRawPath()}）做危险序列检查。凡包含
 * {@code //}、{@code /./}、{@code /../}、末尾 {@code /.}、{@code /..}、分号 {@code ;}
 * （matrix 参数/截断注入）、反斜杠 {@code \}（Tomcat/Nginx 分隔符歧义）或百分号编码
 * {@code %}（如 {@code %2f}→{@code /}、{@code %61}→{@code a} 绕过 Path 断言与角色门禁）
 * 的请求一律拒绝（400 G0101），绝不透传下游。</p>
 *
 * <p>JwtAuthGlobalFilter（ORDER -200）对全量请求前置此护栏；RoleCheckGlobalFilter 及
 * 路由级 RoleCheck 工厂对管理路径做同规则 backstop。两个过滤器由此保证：权限判定永远
 * 基于已通过护栏校验的规范化路径。</p>
 */
public final class RequestPathGuard {

    private RequestPathGuard() {
    }

    /**
     * raw 路径是否含危险序列（null/空视为非法）。
     *
     * @param rawPath 未解码请求路径，如 {@code /api/bank/%61dmin/questions}
     * @return true = 必须拒绝转发
     */
    public static boolean isMalformed(String rawPath) {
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
}
