package com.interviewlab.bank.controller;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 请求上下文小工具：客户端 IP 解析与 UA 截取。
 *
 * <p>IP 取 X-Forwarded-For <b>末跳</b>（rev-sec R1 F1）：网关侧 XffSanitizerGlobalFilter
 * 已剥离客户端伪造的入站 XFF，SCG XForwardedHeadersFilter 以真实 remoteAddr 作为唯一
 * 一跳写入——末跳即网关写入的可信值；即使网关前存在合规代理链（各跳顺序 append），
 * 末跳也是离服务最近的可信代理写入值，客户端注入的首跳伪 IP 不可信。</p>
 *
 * <p>末跳再做<b>基本合法性过滤</b>（rev-sec R1 F1/qual R1 Q4）：非法 IP 格式（畸形
 * 分段/超 255 段值/超长串/非 IP 字符）回退 {@code null}——调用方（限流键/登录日志）
 * 按「位置未知」处理，限流键退化为固定键而非攻击者可控值（防伪造值进入键空间
 * 造成键爆炸或绕过）。</p>
 */
public final class HttpRequests {

    /** 理论最大 IP 串长（IPv6 完整展开 45 字符）；超过即视为畸形，不进入键空间。 */
    private static final int MAX_IP_LENGTH = 45;

    private HttpRequests() {
    }

    /**
     * 客户端 IP：X-Forwarded-For 末跳（网关重写后为真实 remoteAddr 单跳，经格式校验），
     * 否则 remoteAddr；末跳非法格式时返回 {@code null}（调用方按固定键/空值降级处理）。
     */
    public static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] hops = xff.split(",");
            String last = hops[hops.length - 1].trim();
            return isPlausibleIp(last) ? last : null;
        }
        return request.getRemoteAddr();
    }

    public static String userAgent(HttpServletRequest request) {
        return request.getHeader("User-Agent");
    }

    /** 基本 IP 合法性：IPv4 点分四段（0~255）或 IPv6（十六进制段+冒号，含 ::ffff: 映射尾段）。 */
    static boolean isPlausibleIp(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_IP_LENGTH) {
            return false;
        }
        if (value.indexOf('.') >= 0) {
            // IPv4 / IPv4-mapped（::ffff:192.168.0.1）：尾段按 IPv4 校验，前缀须为十六进制冒号序列
            int lastColon = value.lastIndexOf(':');
            if (lastColon >= 0) {
                return isHexColonSequence(value.substring(0, lastColon + 1))
                        && isPlausibleIpv4(value.substring(lastColon + 1));
            }
            return isPlausibleIpv4(value);
        }
        return isHexColonSequence(value) && value.chars().filter(c -> c == ':').count() >= 2;
    }

    /** IPv4：严格四段 0~255 纯数字（不含前导正负号/空白）。 */
    private static boolean isPlausibleIpv4(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            int octet = 0;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    return false;
                }
                octet = octet * 10 + (c - '0');
            }
            if (octet > 255) {
                return false;
            }
        }
        return true;
    }

    /** 仅十六进制数字与冒号，且至少含一个冒号（IPv6 段分隔）。 */
    private static boolean isHexColonSequence(String value) {
        if (value.isEmpty() || value.indexOf(':') < 0) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex && c != ':') {
                return false;
            }
        }
        return true;
    }
}
