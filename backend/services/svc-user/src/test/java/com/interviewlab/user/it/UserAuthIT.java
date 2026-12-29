package com.interviewlab.user.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.user.UserServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.client.RestTemplate;

import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * svc-user L2 集成（06 §3，v2t_user 测试库 + 真实 Redis，任务 AC2）：
 * 注册重名/错误凭证/禁用账号/refresh 一次性/登出黑名单/微信 mock/管理端/internal 全链路，
 * 全部断言语义化 HTTP 状态 + 统一 envelope（03 §3.1/§3.3，禁止 200 假成功）。
 *
 * <p>身份模拟：02 §4 服务只信任网关透传头——登录/刷新/登出把 Token 经
 * Authorization 头交给本服务自解析（svc-user 为除 gateway 外唯一签发方）；
 * me/admin 场景按网关行为把 Token claims 解析后以 X-User-Id/X-User-Name/X-User-Role
 * 头注入。经网关的 Bearer 真链路由 E2E（J1 前半段）验证。</p>
 *
 * <p>客户端用裸 {@link RestTemplate}（JDK SimpleClientHttpRequestFactory）：
 * TestRestTemplate 底层 Apache HttpClient 对 401 响应自动重试认证，流式 body 场景直接抛
 * 「cannot retry due to server authentication」——契约测试需要原样拿到 401 envelope。</p>
 */
@SpringBootTest(classes = UserServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("classpath:sql/truncate-user-tables.sql")
class UserAuthIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    private RestTemplate rest;

    /** 响应（语义化 HTTP 状态 + envelope），契约断言载体。 */
    record Resp(int status, JsonNode body) {
        int code() {
            return body.path("code").asInt(-1);
        }

        String codeText() {
            return body.path("code").asText();
        }

        JsonNode data() {
            return body.get("data");
        }
    }

    @BeforeEach
    void setUpClientAndCleanKeyspace() {
        // JDK HttpClient 工厂：对 401 响应不做 HttpURLConnection 式认证重试（避免
        // 「cannot retry due to server authentication, in streaming mode」），原样回传 envelope
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newHttpClient());
        rest = new RestTemplate(factory);
        // 契约测试需原样拿到 4xx/5xx envelope：禁用默认的异常抛出处理器
        rest.setErrorHandler(new org.springframework.web.client.ResponseErrorHandler() {
            @Override
            public boolean hasError(org.springframework.http.client.ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(org.springframework.http.client.ClientHttpResponse response) {
                // no-op：由断言核验语义化状态码
            }
        });
        // auth 分区键空间清零（黑名单/pair/微信票据/限流），与 @Sql 清表配对
        Set<String> keys = redis.keys("v2:user:auth:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    // ==================== A1 注册 ====================

    @Test
    void a1_register_should_return_userId_and_reject_duplicate_u4101() throws Exception {
        String username = unique("reg");
        Resp resp = post("/auth/register", Map.of("username", username, "password", "passw0rd1"));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.code()).isEqualTo(0);
        assertThat(resp.data().get("userId").asLong()).isPositive();

        // 重名 → 409 U4101（03 §3.4 注册表权威口径）
        Resp dupe = post("/auth/register", Map.of("username", username, "password", "passw0rd1"));
        assertThat(dupe.status()).isEqualTo(409);
        assertThat(dupe.codeText()).isEqualTo("U4101");

        // 格式非法 → 400 U1101；强度不足 → 400 U1102
        Resp bad = post("/auth/register", Map.of("username", "ab", "password", "passw0rd1"));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.codeText()).isEqualTo("U1101");
        Resp weak = post("/auth/register", Map.of("username", unique("reg2"), "password", "1234567"));
        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.codeText()).isEqualTo("U1102");
    }

    // ==================== A2 登录 ====================

    @Test
    void a2_login_should_return_dual_token_and_user_shape() throws Exception {
        String username = unique("login");
        register(username, "passw0rd1");

        Resp resp = post("/auth/login", Map.of("username", username, "password", "passw0rd1"));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.code()).isEqualTo(0);
        assertThat(resp.data().get("accessToken").asText()).isNotBlank();
        assertThat(resp.data().get("refreshToken").asText()).isNotBlank();
        assertThat(resp.data().get("expiresIn").asLong()).isEqualTo(7200L);
        JsonNode user = resp.data().get("user");
        assertThat(user.get("id").asLong()).isPositive();
        assertThat(user.get("username").asText()).isEqualTo(username);
        assertThat(user.get("role").asText()).isEqualTo("USER");
        assertThat(user.has("avatar")).isTrue();
    }

    @Test
    void a2_login_should_reject_bad_credentials_u2101_and_disabled_u2102() throws Exception {
        String username = unique("bad");
        register(username, "passw0rd1");

        Resp wrong = post("/auth/login", Map.of("username", username, "password", "wrong-pass"));
        assertThat(wrong.status()).isEqualTo(401);
        assertThat(wrong.codeText()).isEqualTo("U2101");

        // 不存在用户名与密码错误同码（防枚举）
        Resp ghost = post("/auth/login", Map.of("username", unique("ghost"), "password", "wrong-pass"));
        assertThat(ghost.status()).isEqualTo(401);
        assertThat(ghost.codeText()).isEqualTo("U2101");

        // 禁用 → 403 U2102
        String victim = unique("dis");
        Resp victimReg = post("/auth/register", Map.of("username", victim, "password", "passw0rd1"));
        long victimId = victimReg.data().get("userId").asLong();
        Resp disable = putAdmin("/admin/users/" + victimId + "/status?status=0", null);
        assertThat(disable.code()).isEqualTo(0);
        Resp disabled = post("/auth/login", Map.of("username", victim, "password", "passw0rd1"));
        assertThat(disabled.status()).isEqualTo(403);
        assertThat(disabled.codeText()).isEqualTo("U2102");
    }

    // ==================== A3 刷新 ====================

    @Test
    void a3_refresh_should_issue_new_access_and_consume_refresh_once() throws Exception {
        String username = unique("ref");
        register(username, "passw0rd1");
        Resp login = post("/auth/login", Map.of("username", username, "password", "passw0rd1"));
        String refreshToken = login.data().get("refreshToken").asText();

        Resp resp = postBearer("/auth/refresh", refreshToken);
        assertThat(resp.status()).isEqualTo(200);
        String newAccess = resp.data().get("accessToken").asText();
        assertThat(newAccess).isNotBlank();
        assertThat(resp.data().get("expiresIn").asLong()).isEqualTo(7200L);

        // 新 access 经网关注入身份后可用（模拟透传头）
        Resp me = getWithUser(newAccess);
        assertThat(me.code()).isEqualTo(0);
        assertThat(me.data().get("username").asText()).isEqualTo(username);

        // 重放同一 refresh → 401 G0201（已用）
        Resp reuse = postBearer("/auth/refresh", refreshToken);
        assertThat(reuse.status()).isEqualTo(401);
        assertThat(reuse.codeText()).isEqualTo("G0201");

        // access 冒充 refresh / 伪造 token → G0201
        Resp accessAsRefresh = postBearer("/auth/refresh", newAccess);
        assertThat(accessAsRefresh.codeText()).isEqualTo("G0201");
        Resp garbage = postBearer("/auth/refresh", "not-a-jwt");
        assertThat(garbage.status()).isEqualTo(401);
        assertThat(garbage.codeText()).isEqualTo("G0201");
    }

    // ==================== A4 登出 ====================

    @Test
    void a4_logout_should_blacklist_access_and_paired_refresh() throws Exception {
        String username = unique("out");
        register(username, "passw0rd1");
        Resp login = post("/auth/login", Map.of("username", username, "password", "passw0rd1"));
        String access = login.data().get("accessToken").asText();
        String refresh = login.data().get("refreshToken").asText();

        Resp out = postBearer("/auth/logout", access);
        assertThat(out.status()).isEqualTo(200);
        assertThat(out.code()).isEqualTo(0);
        assertThat(out.data().isNull()).isTrue();

        // access jti 与同会话 refresh jti 均已入黑名单（gateway 读同一 keyspace 后 401，E2E 实测）
        assertThat(redis.hasKey("v2:user:auth:blacklist:" + jtiOf(access))).isTrue();
        assertThat(redis.hasKey("v2:user:auth:blacklist:" + jtiOf(refresh))).isTrue();

        // 已登出的 refresh 不能续期
        Resp reuse = postBearer("/auth/refresh", refresh);
        assertThat(reuse.status()).isEqualTo(401);
        assertThat(reuse.codeText()).isEqualTo("G0201");
    }

    // ==================== A5/A6 资料 ====================

    @Test
    void a5_me_should_require_auth_and_return_profile_shape() throws Exception {
        String username = unique("me");
        register(username, "passw0rd1");
        String access = accessOf(username);

        // 匿名（无透传身份）→ 401 G0201
        Resp anon = get("/me");
        assertThat(anon.status()).isEqualTo(401);
        assertThat(anon.codeText()).isEqualTo("G0201");

        Resp me = getWithUser(access);
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.code()).isEqualTo(0);
        assertThat(me.data().get("username").asText()).isEqualTo(username);
        assertThat(me.data().get("role").asText()).isEqualTo("USER");
        assertThat(me.data().get("createdAt").asText()).contains("-");
        assertThat(me.data().has("lastLoginAt")).isTrue();
    }

    @Test
    void a6_update_me_should_change_nickname_and_avatar() throws Exception {
        String username = unique("upd");
        register(username, "passw0rd1");
        String access = accessOf(username);
        Resp resp = putWithUser("/me", access, Map.of("nickname", "新昵称", "avatar", "https://a/2.png"));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("nickname").asText()).isEqualTo("新昵称");
        assertThat(resp.data().get("avatar").asText()).isEqualTo("https://a/2.png");
    }

    // ==================== A7 改密 ====================

    @Test
    void a7_change_password_should_verify_old_and_strength() throws Exception {
        String username = unique("pwd");
        register(username, "passw0rd1");
        String access = accessOf(username);

        Resp wrongOld = putWithUser("/me/password", access,
                Map.of("oldPassword", "wrong", "newPassword", "new-pass1"));
        assertThat(wrongOld.status()).isEqualTo(401);
        assertThat(wrongOld.codeText()).isEqualTo("U2101");

        Resp weak = putWithUser("/me/password", access,
                Map.of("oldPassword", "passw0rd1", "newPassword", "1234567"));
        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.codeText()).isEqualTo("U1102");

        // 格式不符（含空白）→ 同码 U1102（qual R1：A7 无 U1101，密码维度统一 U1102）
        Resp badFormat = putWithUser("/me/password", access,
                Map.of("oldPassword", "passw0rd1", "newPassword", "a b1c1d1"));
        assertThat(badFormat.status()).isEqualTo(400);
        assertThat(badFormat.codeText()).as("A7 格式不符不得报 U1101").isEqualTo("U1102");

        Resp ok = putWithUser("/me/password", access,
                Map.of("oldPassword", "passw0rd1", "newPassword", "new-pass1"));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.code()).isEqualTo(0);

        // 旧密码失效、新密码可登录
        assertThat(post("/auth/login", Map.of("username", username, "password", "passw0rd1")).codeText())
                .isEqualTo("U2101");
        assertThat(post("/auth/login", Map.of("username", username, "password", "new-pass1")).code()).isEqualTo(0);
    }

    // ==================== A8~A11 微信 mock ====================

    @Test
    void a8_a11_wechat_mock_full_flow() throws Exception {
        Resp config = get("/auth/wechat/config");
        assertThat(config.code()).isEqualTo(0);
        assertThat(config.data().get("mockEnabled").asBoolean()).isTrue();

        Resp qr = post("/auth/wechat/qrcode", null);
        assertThat(qr.status()).isEqualTo(200);
        String ticket = qr.data().get("ticket").asText();
        assertThat(qr.data().get("qrcodeContent").asText()).contains(ticket);
        assertThat(qr.data().get("expireInSeconds").asLong()).isEqualTo(300L);

        Resp waiting = get("/auth/wechat/status?ticket=" + ticket);
        assertThat(waiting.data().get("state").asText()).isEqualTo("WAITING");

        Resp confirm = post("/auth/wechat/mock/confirm?ticket=" + ticket, null);
        assertThat(confirm.status()).isEqualTo(200);
        assertThat(confirm.data().get("state").asText()).isEqualTo("CONFIRMED");

        // 取走（token+user）→ 一次性 → EXPIRED
        Resp picked = get("/auth/wechat/status?ticket=" + ticket);
        assertThat(picked.data().get("state").asText()).isEqualTo("CONFIRMED");
        assertThat(picked.data().get("token").asText()).isNotBlank();
        assertThat(picked.data().get("user").get("role").asText()).isEqualTo("USER");
        Resp expired = get("/auth/wechat/status?ticket=" + ticket);
        assertThat(expired.data().get("state").asText()).isEqualTo("EXPIRED");

        // 同 openid 二次扫码登录同一账号（1.0 验收语义）
        Resp qr2 = post("/auth/wechat/qrcode", null);
        post("/auth/wechat/mock/confirm?ticket=" + qr2.data().get("ticket").asText(), null);
        Resp picked2 = get("/auth/wechat/status?ticket=" + qr2.data().get("ticket").asText());
        assertThat(picked2.data().get("user").get("id").asLong())
                .isEqualTo(picked.data().get("user").get("id").asLong());
    }

    // ==================== A12~A15 管理端 ====================

    @Test
    void a12_admin_page_should_list_and_filter() throws Exception {
        String username = unique("adm");
        register(username, "passw0rd1");

        Resp resp = getAdmin("/admin/users?page=1&size=20");
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("list").size()).isGreaterThanOrEqualTo(1);
        assertThat(resp.data().get("total").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(resp.data().get("page").asInt()).isEqualTo(1);

        Resp filtered = getAdmin("/admin/users?page=1&size=20&keyword=" + username);
        assertThat(filtered.data().get("total").asLong()).isEqualTo(1);
        assertThat(filtered.data().get("list").get(0).get("username").asText()).isEqualTo(username);

        // rev-arch R1 F-ARCH-03：分页参数校验生效（@Valid PageReq @Min(1)/@Max(100)）
        Resp tooBig = getAdmin("/admin/users?page=1&size=101");
        assertThat(tooBig.status()).as("size>100 必须被 @Valid 拦为 400").isEqualTo(400);
        assertThat(tooBig.codeText()).isEqualTo("G0101");
        Resp negative = getAdmin("/admin/users?page=1&size=-1");
        assertThat(negative.status()).as("size<1 必须被 @Valid 拦为 400").isEqualTo(400);
        assertThat(negative.codeText()).isEqualTo("G0101");
        Resp longKeyword = getAdmin("/admin/users?page=1&size=20&keyword=" + "k".repeat(51));
        assertThat(longKeyword.status()).as("keyword>50 必须被方法级校验拦为 400").isEqualTo(400);
        assertThat(longKeyword.codeText()).isEqualTo("G0101");
    }

    /** LIKE 通配符按字面匹配（rev-qual 快改）：keyword 含 % 时只命中含字面 % 的用户。 */
    @Test
    void a12_keyword_should_match_wildcard_characters_literally() throws Exception {
        String hex = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String wildcardUser = "kw%r" + hex;   // 含字面 %
        String decoyUser = "kwzr" + hex;      // 不含 %，但未转义 LIKE 模式会误命中
        register(wildcardUser, "passw0rd1");
        register(decoyUser, "passw0rd1");

        // % → %25 预编码后以 URI 对象直传（绕开 RestTemplate 模板二次编码），服务端解码 keyword = "kw%r"+hex
        java.net.URI uri = java.net.URI.create(
                "http://localhost:" + port + "/admin/users?page=1&size=20&keyword=kw%25r" + hex);
        ResponseEntity<String> response = rest.exchange(uri, HttpMethod.GET,
                new HttpEntity<>(null, adminHeaders()), String.class);
        Resp resp = new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
        assertThat(resp.status()).isEqualTo(200);
        assertThat(resp.data().get("total").asLong())
                .as("通配符已转义：只命中含字面 % 的用户，不误命中 kwzr 前缀")
                .isEqualTo(1);
        assertThat(resp.data().get("list").get(0).get("username").asText()).isEqualTo(wildcardUser);
    }

    @Test
    void admin_endpoints_should_guard_role_and_validate_input() throws Exception {
        String username = unique("guard");
        Resp reg = register(username, "passw0rd1");
        long userId = reg.data().get("userId").asLong();

        // 匿名直连（无透传身份）→ 403 O2101（服务端二次校验）
        Resp anon = get("/admin/users?page=1&size=20");
        assertThat(anon.status()).isEqualTo(403);
        assertThat(anon.codeText()).isEqualTo("O2101");

        // USER 直连 → 403 O2101
        String userAccess = accessOf(username);
        Resp asUser = getWithUserAsRole("/admin/users?page=1&size=20", userAccess);
        assertThat(asUser.status()).isEqualTo(403);
        assertThat(asUser.codeText()).isEqualTo("O2101");

        // ADMIN：非法 status/role → 400 G0101；用户不存在 → 404 U3101
        Resp badStatus = putAdmin("/admin/users/" + userId + "/status?status=2", null);
        assertThat(badStatus.status()).isEqualTo(400);
        assertThat(badStatus.codeText()).isEqualTo("G0101");
        assertThat(putAdmin("/admin/users/" + userId + "/role?role=SUPER", null).codeText()).isEqualTo("G0101");
        Resp missing = putAdmin("/admin/users/999999/status?status=0", null);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.codeText()).isEqualTo("U3101");

        // A14 改角色 → 生效
        assertThat(putAdmin("/admin/users/" + userId + "/role?role=ADMIN", null).code()).isEqualTo(0);
        Resp page = getAdmin("/admin/users?page=1&size=100&keyword=" + username);
        assertThat(page.data().get("list").get(0).get("role").asText()).isEqualTo("ADMIN");

        // A15 重置密码：弱密码 U1102；格式不符（含空白）同码 U1102（qual R1：A15 无 U1101）；合法后新密码可登录
        Resp weak = putAdmin("/admin/users/" + userId + "/password", Map.of("password", "1234567"));
        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.codeText()).isEqualTo("U1102");
        Resp badFormat = putAdmin("/admin/users/" + userId + "/password", Map.of("password", "a b1c1d1"));
        assertThat(badFormat.status()).isEqualTo(400);
        assertThat(badFormat.codeText()).as("A15 格式不符不得报 U1101").isEqualTo("U1102");
        assertThat(putAdmin("/admin/users/" + userId + "/password", Map.of("password", "reset-pass1")).code())
                .isEqualTo(0);
        assertThat(post("/auth/login", Map.of("username", username, "password", "reset-pass1")).code()).isEqualTo(0);
    }

    // ==================== A13/A14 守卫（rev-qual 快改） ====================

    @Test
    void admin_guards_should_reject_self_disable_and_last_admin_demotion() throws Exception {
        Resp reg = register(unique("selfg"), "passw0rd1");
        long selfId = reg.data().get("userId").asLong();

        // 管理员禁用自己 → 400 G0101（防误操作自断管理入口）
        Resp selfDisable = putAsAdmin("/admin/users/" + selfId + "/status?status=0", selfId, null);
        assertThat(selfDisable.status()).isEqualTo(400);
        assertThat(selfDisable.codeText()).isEqualTo("G0101");

        // 升级自己为 ADMIN（此时全库仅这一名 ADMIN）
        Resp promote = putAsAdmin("/admin/users/" + selfId + "/role?role=ADMIN", selfId, null);
        assertThat(promote.code()).isEqualTo(0);

        // 降级最后一名 ADMIN → 400 G0101（系统必须保留至少一名管理员）
        Resp demote = putAsAdmin("/admin/users/" + selfId + "/role?role=USER", selfId, null);
        assertThat(demote.status()).isEqualTo(400);
        assertThat(demote.codeText()).isEqualTo("G0101");

        // 再注册一名并升为 ADMIN 后，降级原管理员放行
        Resp other = register(unique("admin2"), "passw0rd1");
        long otherId = other.data().get("userId").asLong();
        assertThat(putAsAdmin("/admin/users/" + otherId + "/role?role=ADMIN", selfId, null).code()).isEqualTo(0);
        assertThat(putAsAdmin("/admin/users/" + selfId + "/role?role=USER", selfId, null).code()).isEqualTo(0);
    }

    // ==================== A3 并发重放（rev-arch R1 F-ARCH-05a） ====================

    @Test
    void a3_refresh_concurrent_replay_exactly_one_success() throws Exception {
        String username = unique("conc");
        register(username, "passw0rd1");
        Resp login = post("/auth/login", Map.of("username", username, "password", "passw0rd1"));
        String refreshToken = login.data().get("refreshToken").asText();

        int threads = 4;
        java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(threads);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            java.util.List<java.util.concurrent.Future<Resp>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    return postBearer("/auth/refresh", refreshToken);
                }));
            }
            int success = 0;
            int replay = 0;
            for (java.util.concurrent.Future<Resp> future : futures) {
                Resp r = future.get();
                if (r.status() == 200) {
                    success++;
                } else {
                    assertThat(r.status()).isEqualTo(401);
                    assertThat(r.codeText()).isEqualTo("G0201");
                    replay++;
                }
            }
            assertThat(success).as("SET NX 原子消费：同一 refresh 并发重放恰好一次成功").isEqualTo(1);
            assertThat(replay).isEqualTo(threads - 1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ==================== A16~A18 internal ====================

    @Test
    void a16_a18_internal_should_serve_batch_summary_trend() throws Exception {
        String u1 = unique("in1");
        String u2 = unique("in2");
        Resp r1 = register(u1, "passw0rd1");
        Resp r2 = register(u2, "passw0rd1");
        long id1 = r1.data().get("userId").asLong();
        long id2 = r2.data().get("userId").asLong();

        // A16 批量：按入参序、缺失跳过
        Resp batch = get("/internal/user/users/batch?ids=" + id1 + ",999999," + id2);
        assertThat(batch.status()).isEqualTo(200);
        JsonNode list = batch.data();
        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(0).get("id").asLong()).isEqualTo(id1);
        assertThat(list.get(0).get("username").asText()).isEqualTo(u1);
        assertThat(list.get(0).has("status")).isTrue();

        // A17 汇总
        Resp summary = get("/internal/user/stats/summary");
        assertThat(summary.code()).isEqualTo(0);
        assertThat(summary.data().get("total").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(summary.data().get("newToday").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(summary.data().get("disabledCount").asLong()).isGreaterThanOrEqualTo(0);

        // A18 趋势：默认 30 天 0 填充；越界 G0101
        Resp trend = get("/internal/user/stats/trend?days=30");
        assertThat(trend.status()).isEqualTo(200);
        assertThat(trend.data().size()).isEqualTo(30);
        assertThat(trend.data().get(29).get("date").asText()).isNotBlank();
        Resp badTrend = get("/internal/user/stats/trend?days=91");
        assertThat(badTrend.status()).isEqualTo(400);
        assertThat(badTrend.codeText()).isEqualTo("G0101");
    }

    // ==================== helpers ====================

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private Resp register(String username, String password) throws Exception {
        return post("/auth/register", Map.of("username", username, "password", password));
    }

    private String accessOf(String username) throws Exception {
        return post("/auth/login", Map.of("username", username, "password", "passw0rd1"))
                .data().get("accessToken").asText();
    }

    private static String jtiOf(String token) throws Exception {
        String[] parts = token.split("\\.");
        JsonNode payload = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));
        return payload.get("jti").asText();
    }

    /** 模拟网关（02 §4）：解析 access claims 后以透传头携带身份。 */
    private HttpHeaders userHeaders(String access, String roleOverride) throws Exception {
        String[] parts = access.split("\\.");
        JsonNode payload = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(payload.get("uid").asLong()));
        String uname = payload.path("uname").asText();
        if (!uname.isEmpty()) {
            headers.set("X-User-Name", uname);
        }
        headers.set("X-User-Role", roleOverride != null ? roleOverride : payload.path("role").asText());
        return headers;
    }

    private Resp post(String url, Object body) throws Exception {
        return exchange(url, HttpMethod.POST, body, new HttpHeaders());
    }

    private Resp postBearer(String url, String bearerToken) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Bearer " + bearerToken);
        return exchange(url, HttpMethod.POST, null, headers);
    }

    private Resp get(String url) throws Exception {
        return exchange(url, HttpMethod.GET, null, new HttpHeaders());
    }

    private Resp getWithUser(String access) throws Exception {
        return exchange("/me", HttpMethod.GET, null, userHeaders(access, null));
    }

    private Resp putWithUser(String url, String access, Object body) throws Exception {
        return exchange(url, HttpMethod.PUT, body, userHeaders(access, null));
    }

    /** USER 身份访问管理路径（服务端二次校验应拒）。 */
    private Resp getWithUserAsRole(String url, String access) throws Exception {
        return exchange(url, HttpMethod.GET, null, userHeaders(access, "USER"));
    }

    private Resp getAdmin(String url) throws Exception {
        return exchange(url, HttpMethod.GET, null, adminHeaders());
    }

    private Resp putAdmin(String url, Object body) throws Exception {
        return exchange(url, HttpMethod.PUT, body, adminHeaders());
    }

    /** 以指定透传身份（网关行为模拟）执行管理端 PUT，selfId 即操作者自身 id。 */
    private Resp putAsAdmin(String url, long actorId, Object body) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(actorId));
        headers.set("X-User-Name", "actor" + actorId);
        headers.set("X-User-Role", "ADMIN");
        return exchange(url, HttpMethod.PUT, body, headers);
    }

    private static HttpHeaders adminHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", "1");
        headers.set("X-User-Name", "root");
        headers.set("X-User-Role", "ADMIN");
        return headers;
    }

    private Resp exchange(String url, HttpMethod method, Object body, HttpHeaders headers) throws Exception {
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + url, method,
                new HttpEntity<>(body, headers), String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }
}
