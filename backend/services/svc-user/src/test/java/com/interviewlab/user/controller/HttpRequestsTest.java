package com.interviewlab.user.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 客户端 IP 解析（rev-sec R1 F1）：XFF 末跳取值——客户端注入的首跳伪 IP 不可信，
 * 网关剥离重写后末跳恒为可信值。
 */
class HttpRequestsTest {

    @Test
    void should_take_last_xff_hop_ignoring_forged_prefix() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "6.6.6.6, 7.7.7.7, 127.0.0.1");
        assertThat(HttpRequests.clientIp(request))
                .as("伪造首跳 6.6.6.6 不得采信，取末跳")
                .isEqualTo("127.0.0.1");
    }

    @Test
    void should_tolerate_spaces_and_single_hop() {
        MockHttpServletRequest single = new MockHttpServletRequest();
        single.addHeader("X-Forwarded-For", "10.1.2.3");
        assertThat(HttpRequests.clientIp(single)).isEqualTo("10.1.2.3");

        MockHttpServletRequest spaces = new MockHttpServletRequest();
        spaces.addHeader("X-Forwarded-For", " 10.1.2.4 ");
        assertThat(HttpRequests.clientIp(spaces)).isEqualTo("10.1.2.4");
    }

    @Test
    void should_fall_back_to_remote_addr_without_xff() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.168.1.9");
        assertThat(HttpRequests.clientIp(request)).isEqualTo("192.168.1.9");

        MockHttpServletRequest blankXff = new MockHttpServletRequest();
        blankXff.setRemoteAddr("192.168.1.10");
        blankXff.addHeader("X-Forwarded-For", "  ");
        assertThat(HttpRequests.clientIp(blankXff)).isEqualTo("192.168.1.10");
    }

    // ---- 末跳基本合法性过滤（rev-sec R1 F1/qual R1 Q4）：畸形 → null → 限流键退化为固定键 ----

    @Test
    void should_return_null_when_last_hop_malformed() {
        // 非法格式矩阵：非 IP 字符 / 畸形分段 / 段值越界 / 空段 / 控制符
        String[][] malformed = {
                {"1.2.3.4, not-an-ip"},
                {"1.2.3.4, 999.999.999.999"},
                {"1.2.3.4, 10.0.0"},
                {"1.2.3.4, ,"},   // 空段收尾
                {";;;"}, {"<script>1.2.3.4</script>"},
                {"1.2.3.4, 10.0.0.-1"}, {"1.2.3.4, 0x7f.0.0.1"},
        };
        for (String[] caseXff : malformed) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader("X-Forwarded-For", caseXff[0]);
            assertThat(HttpRequests.clientIp(request))
                    .as("畸形末跳 [%s] 必须回退 null（不可进限流键空间）", caseXff[0])
                    .isNull();
        }
    }

    @Test
    void should_return_null_when_last_hop_overlong() {
        String overlong = "1.2.3.4, " + "9".repeat(300);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", overlong);
        assertThat(HttpRequests.clientIp(request))
                .as("超长末跳（>45）必须回退 null，防攻击者可控长串进入键空间")
                .isNull();
    }

    @Test
    void should_accept_ipv6_and_ipv4_mapped_last_hop() {
        MockHttpServletRequest v6 = new MockHttpServletRequest();
        v6.addHeader("X-Forwarded-For", "::1");
        assertThat(HttpRequests.clientIp(v6)).isEqualTo("::1");

        MockHttpServletRequest v6Full = new MockHttpServletRequest();
        v6Full.addHeader("X-Forwarded-For", "2001:db8::1");
        assertThat(HttpRequests.clientIp(v6Full)).isEqualTo("2001:db8::1");

        MockHttpServletRequest mapped = new MockHttpServletRequest();
        mapped.addHeader("X-Forwarded-For", "::ffff:10.0.0.5");
        assertThat(HttpRequests.clientIp(mapped)).isEqualTo("::ffff:10.0.0.5");

        // IPv6 畸形：非十六进制字符
        MockHttpServletRequest badV6 = new MockHttpServletRequest();
        badV6.addHeader("X-Forwarded-For", "2001:db8::gg");
        assertThat(HttpRequests.clientIp(badV6)).isNull();
    }

    @Test
    void should_validate_ip_shapes_unit_level() {
        assertThat(HttpRequests.isPlausibleIp("192.168.0.1")).isTrue();
        assertThat(HttpRequests.isPlausibleIp("0.0.0.0")).isTrue();
        assertThat(HttpRequests.isPlausibleIp("255.255.255.255")).isTrue();
        assertThat(HttpRequests.isPlausibleIp("256.1.1.1")).isFalse();
        assertThat(HttpRequests.isPlausibleIp("1.1.1.01")).isTrue();      // 前导零仍为纯数字段（基本校验放行）
        assertThat(HttpRequests.isPlausibleIp("-1.1.1.1")).isFalse();     // 负号拒绝
        assertThat(HttpRequests.isPlausibleIp("1.1.1.1 ")).isFalse();     // 未 trim 的空白
        assertThat(HttpRequests.isPlausibleIp("")).isFalse();
        assertThat(HttpRequests.isPlausibleIp(null)).isFalse();
        assertThat(HttpRequests.isPlausibleIp("9".repeat(46))).isFalse();
        assertThat(HttpRequests.isPlausibleIp("::ffff:192.168.0.1")).isTrue();
        assertThat(HttpRequests.isPlausibleIp("::ffff:300.1.1.1")).isFalse();
        assertThat(HttpRequests.isPlausibleIp("a:b:c:d:e:f:1:2")).isTrue();
        assertThat(HttpRequests.isPlausibleIp("::")).isTrue();            // 未指定地址（合法 IPv6 形态）
        assertThat(HttpRequests.isPlausibleIp("ab:cd")).isFalse();        // 单冒号不是合法 IPv6 形态（基本校验）
        assertThat(HttpRequests.isPlausibleIp("abcd")).isFalse();         // 无冒号非 IPv4 → 拒绝
    }
}
