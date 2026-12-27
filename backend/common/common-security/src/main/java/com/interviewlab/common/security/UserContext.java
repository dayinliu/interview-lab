package com.interviewlab.common.security;

/**
 * 用户上下文（ThreadLocal）：由 {@link UserContextFilter} 装配（Servlet 条件），
 * 业务代码经 {@code UserContext.get()} 取当前用户。
 *
 * <p><b>线程池复用泄漏防线</b>：Filter 在 {@code finally} 中调用 {@link #clear()}，
 * 任何手动 set 的地方也必须配对 clear。</p>
 */
public final class UserContext {

    private static final ThreadLocal<UserPrincipal> CONTEXT = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(UserPrincipal principal) {
        CONTEXT.set(principal);
    }

    /** 当前用户，匿名（未装配）返回 null。 */
    public static UserPrincipal get() {
        return CONTEXT.get();
    }

    /** 当前用户 id，匿名返回 null。 */
    public static Long getUserId() {
        UserPrincipal p = CONTEXT.get();
        return p != null ? p.userId() : null;
    }

    public static boolean isAdmin() {
        UserPrincipal p = CONTEXT.get();
        return p != null && p.isAdmin();
    }

    /** 必须清干净，防止线程池复用把上一个请求的身份串给下一个请求。 */
    public static void clear() {
        CONTEXT.remove();
    }
}
