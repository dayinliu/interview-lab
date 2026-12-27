package com.interviewlab.common.redis;

import java.util.regex.Pattern;

/**
 * Redis Key 规范（02 §9，冻结）：强制格式 {@code lab:{svc}:{domain}:{key}}，
 * 如 {@code lab:ai:quota:20261227:1001}。段名非空且不含空白/冒号；
 * 各服务只写自己 db 的分区（禁止跨 db 写）。
 */
public final class KeyBuilder {

    public static final String PREFIX = "lab";

    // 服务前缀常量（与 02 §2 服务拆分一致）
    public static final String SVC_GATEWAY = "gateway";
    public static final String SVC_USER = "user";
    public static final String SVC_BANK = "bank";
    public static final String SVC_LEARNING = "learning";
    public static final String SVC_EXAM = "exam";
    public static final String SVC_AI = "ai";
    public static final String SVC_ADMIN = "admin";

    // 常用 domain 常量（02 §9 db 分区用途）
    public static final String DOMAIN_AUTH = "auth";
    public static final String DOMAIN_QUOTA = "quota";
    public static final String DOMAIN_CACHE = "cache";

    private static final Pattern VALID_SEGMENT = Pattern.compile("\\S+");

    private KeyBuilder() {
    }

    /**
     * 构造合法 key：{@code lab:{svc}:{domain}:{key}}。
     * svc/domain 段：非空且不含空白/冒号；key 段：非空且不含空白，
     * 可含冒号子键（02 §9 示例 {@code lab:ai:quota:20261227:1001}）。
     *
     * @throws IllegalArgumentException 段名非法
     */
    public static String build(String svc, String domain, String key) {
        validateSegment("svc", svc);
        validateSegment("domain", domain);
        validateKey(key);
        return PREFIX + ":" + svc + ":" + domain + ":" + key;
    }

    private static void validateSegment(String label, String segment) {
        if (segment == null || !VALID_SEGMENT.matcher(segment).matches()
                || segment.indexOf(':') >= 0) {
            throw new IllegalArgumentException(
                    "Redis Key 段[" + label + "]非法（要求非空且不含空白/冒号）: " + segment);
        }
    }

    private static void validateKey(String key) {
        if (key == null || !VALID_SEGMENT.matcher(key).matches()) {
            throw new IllegalArgumentException(
                    "Redis Key 段[key]非法（要求非空且不含空白）: " + key);
        }
    }
}
