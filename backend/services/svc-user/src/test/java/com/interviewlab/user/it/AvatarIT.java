package com.interviewlab.user.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewlab.user.UserServiceApplication;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.entity.UserAvatar;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserAvatarMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * v2 头像接口增量 L2 集成（v2t_user 隔离库 + 真实 Redis，AV01~04）：
 * 上传/覆盖持久化与版本标记、拒绝矩阵原状保留、身份隔离与并发不覆盖、恢复默认幂等。
 * 身份模拟与客户端约束沿用 {@link UserAuthIT}（裸 RestTemplate、透传头模拟网关、
 * 语义化 HTTP 状态 + 统一 envelope 断言，禁止 200 假成功）。
 */
@SpringBootTest(classes = UserServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
@Sql("classpath:sql/truncate-user-tables.sql")
class AvatarIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MARKER_PREFIX = "/api/user/me/avatar?v=";

    @LocalServerPort
    private int port;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private UserAvatarMapper userAvatarMapper;

    private RestTemplate rest;

    record Resp(int status, JsonNode body) {
        String codeText() {
            return body.path("code").asText();
        }

        JsonNode data() {
            return body.get("data");
        }
    }

    @BeforeEach
    void setUpClientAndCleanKeyspace() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newHttpClient());
        rest = new RestTemplate(factory);
        rest.setErrorHandler(new org.springframework.web.client.ResponseErrorHandler() {
            @Override
            public boolean hasError(org.springframework.http.client.ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(org.springframework.http.client.ClientHttpResponse response) {
                // no-op：断言语义化状态码
            }
        });
        Set<String> keys = redis.keys("v2:user:auth:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    // ==================== 夹具：真实图片运行期合成 ====================

    /** 运行期合成 w×h JPEG，seed 决定像素内容（区分两次上传）。 */
    private static byte[] jpeg(int w, int h, int seed) {
        try {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    img.setRGB(x, y, (((x + seed) * 7) % 256 << 16) | (((y + seed) * 11) % 256 << 8) | ((x + y + seed) % 256));
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, "jpg", out)) {
                throw new IllegalStateException("no jpeg writer");
            }
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] png(int w, int h) {
        try {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, "png", out)) {
                throw new IllegalStateException("no png writer");
            }
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ==================== helpers ====================

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private long register(String username) throws Exception {
        Resp resp = post("/auth/register", Map.of("username", username, "password", "passw0rd1"));
        assertThat(resp.codeText()).isEqualTo("0");
        return resp.data().get("userId").asLong();
    }

    private String accessOf(String username) throws Exception {
        Resp login = post("/auth/login", Map.of("username", username, "password", "passw0rd1"));
        assertThat(login.codeText()).isEqualTo("0");
        return login.data().get("accessToken").asText();
    }

    /** 模拟网关（02 §4）：解析 access claims 后以透传头携带身份。 */
    private HttpHeaders userHeaders(String access) throws Exception {
        String[] parts = access.split("\\.");
        JsonNode payload = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", String.valueOf(payload.get("uid").asLong()));
        headers.set("X-User-Name", payload.path("uname").asText());
        headers.set("X-User-Role", payload.path("role").asText());
        return headers;
    }

    private static HttpHeaders adminHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", "1");
        headers.set("X-User-Name", "root");
        headers.set("X-User-Role", "ADMIN");
        return headers;
    }

    private Resp post(String url, Object body) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + url, HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }

    private Resp putJson(String url, String access, Object body) throws Exception {
        HttpHeaders headers = userHeaders(access);
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + url, HttpMethod.PUT,
                new HttpEntity<>(body, headers), String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }

    /** POST /me/avatar multipart（file 字段，带透传身份）。 */
    private Resp uploadAvatar(String access, byte[] bytes, String filename) throws Exception {
        HttpHeaders headers = userHeaders(access);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + "/me/avatar", HttpMethod.POST,
                new HttpEntity<>(parts, headers), String.class);
        String body = response.getBody();
        return new Resp(response.getStatusCode().value(), body == null
                ? com.fasterxml.jackson.databind.node.NullNode.getInstance() : MAPPER.readTree(body));
    }

    private Resp uploadAvatarNoAuth(byte[] bytes) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "avatar.jpg";
            }
        });
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + "/me/avatar", HttpMethod.POST,
                new HttpEntity<>(parts, headers), String.class);
        String body = response.getBody();
        return new Resp(response.getStatusCode().value(), body == null
                ? com.fasterxml.jackson.databind.node.NullNode.getInstance() : MAPPER.readTree(body));
    }

    private Resp getAvatar(String access) throws Exception {
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + "/me/avatar", HttpMethod.GET,
                new HttpEntity<>(null, userHeaders(access)), String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }

    private ResponseEntity<String> getAvatarRaw(String access) throws Exception {
        return rest.exchange("http://localhost:" + port + "/me/avatar", HttpMethod.GET,
                new HttpEntity<>(null, userHeaders(access)), String.class);
    }

    private Resp deleteAvatar(String access) throws Exception {
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + "/me/avatar", HttpMethod.DELETE,
                new HttpEntity<>(null, userHeaders(access)), String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }

    private Resp get(String url) throws Exception {
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + url, HttpMethod.GET,
                new HttpEntity<>(null, new HttpHeaders()), String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }

    private Resp exchangeResp(String url, HttpMethod method, HttpEntity<?> entity) throws Exception {
        ResponseEntity<String> response = rest.exchange("http://localhost:" + port + url, method, entity, String.class);
        return new Resp(response.getStatusCode().value(), MAPPER.readTree(response.getBody()));
    }

    /** GET 头像 data 并解码为字节；data null（无头像）返回 null。 */
    private byte[] avatarBytesOrNull(String access) throws Exception {
        Resp resp = getAvatar(access);
        assertThat(resp.status()).isEqualTo(200);
        JsonNode data = resp.data();
        if (data == null || data.isNull()) {
            return null;
        }
        String base64 = data.get("imageBase64").asText();
        assertThat(base64).as("裸 JPEG Base64，无 data URL 前缀").doesNotStartWith("data:");
        return Base64.getDecoder().decode(base64);
    }

    /** DB 一致性：sys_user.avatar 标记 + user_avatar 行（字节、单行）同断言。 */
    private void assertStoredConsistent(long userId, String expectedMarker, byte[] expectedBytes) {
        SysUser user = sysUserMapper.selectById(userId);
        assertThat(user.getAvatar()).as("sys_user.avatar 标记").isEqualTo(expectedMarker);
        UserAvatar row = userAvatarMapper.selectById(userId);
        if (expectedBytes == null) {
            assertThat(row).as("user_avatar 行应已删除").isNull();
        } else {
            assertThat(row).as("user_avatar 行应存在（每账号最多一张）").isNotNull();
            assertThat(row.getJpeg()).as("持久化字节与 GET 返回一致").isEqualTo(expectedBytes);
        }
    }

    // ==================== AV01：上传/覆盖/持久化/版本标记 ====================

    @Test
    void av01_upload_read_replace_persist_with_version_marker() throws Exception {
        String username = unique("av1");
        long userId = register(username);
        String access = accessOf(username);

        // 初始无头像：data null
        assertThat(avatarBytesOrNull(access)).isNull();

        // 首传：标记 v=1，GET 返回裸 JPEG Base64（no-store），DB 字节一致
        byte[] imgA = jpeg(320, 320, 1);
        Resp up = uploadAvatar(access, imgA, "a.jpg");
        assertThat(up.status()).isEqualTo(200);
        assertThat(up.codeText()).isEqualTo("0");
        assertThat(up.data().get("avatar").asText()).isEqualTo(MARKER_PREFIX + "1");

        ResponseEntity<String> raw = getAvatarRaw(access);
        assertThat(raw.getHeaders().getCacheControl()).as("Cache-Control: no-store").contains("no-store");
        byte[] servedA = avatarBytesOrNull(access);
        assertThat(servedA).isNotNull();
        assertThat(servedA[0] & 0xFF).isEqualTo(0xFF);
        assertThat(servedA[1] & 0xFF).isEqualTo(0xD8);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(servedA));
        assertThat(decoded.getWidth()).isEqualTo(320);
        assertThat(decoded.getHeight()).isEqualTo(320);
        assertStoredConsistent(userId, MARKER_PREFIX + "1", servedA);

        // A5 展示同一标记（顶栏/资料同源）
        Resp me = exchangeResp("/me", HttpMethod.GET, new HttpEntity<>(null, userHeaders(access)));
        assertThat(me.data().path("avatar").asText()).isEqualTo(MARKER_PREFIX + "1");

        // 覆盖：版本 +1，GET 返回新图，仍只有一行
        byte[] imgB = jpeg(320, 320, 2);
        Resp up2 = uploadAvatar(access, imgB, "b.jpg");
        assertThat(up2.codeText()).isEqualTo("0");
        assertThat(up2.data().get("avatar").asText()).isEqualTo(MARKER_PREFIX + "2");
        byte[] servedB = avatarBytesOrNull(access);
        assertThat(servedB).as("替换后内容已更新").isNotEqualTo(servedA);
        assertStoredConsistent(userId, MARKER_PREFIX + "2", servedB);
        assertThat(userAvatarMapper.selectById(userId).getVersion()).isEqualTo(2);
        assertThat(sysUserMapper.selectById(userId).getAvatar()).isEqualTo(MARKER_PREFIX + "2");

        // A6 改昵称后标记不受影响（目标列更新不覆盖头像）
        Resp rename = putJson("/me", access, Map.of("nickname", "改名不改头像"));
        assertThat(rename.codeText()).isEqualTo("0");
        assertThat(sysUserMapper.selectById(userId).getAvatar()).isEqualTo(MARKER_PREFIX + "2");
        assertThat(avatarBytesOrNull(access)).isEqualTo(servedB);
    }

    // ==================== AV02：拒绝矩阵原状保留，无孤立数据 ====================

    @Test
    void av02_rejections_leave_original_avatar_intact() throws Exception {
        String username = unique("av2");
        long userId = register(username);
        String access = accessOf(username);
        byte[] imgA = jpeg(320, 320, 3);
        assertThat(uploadAvatar(access, imgA, "a.jpg").codeText()).isEqualTo("0");
        byte[] servedA = avatarBytesOrNull(access);

        // 超限（>512KiB 且 ≤1MB：到服务端校验管线拒绝）
        byte[] oversize = new byte[imgA.length + 512 * 1024];
        System.arraycopy(imgA, 0, oversize, 0, imgA.length);
        Resp over = uploadAvatar(access, oversize, "big.jpg");
        assertThat(over.status()).isEqualTo(400);
        assertThat(over.codeText()).isEqualTo("G0101");

        // 容器层越限（>1MB → MaxUploadSizeExceededException → 本地 400 G0101）
        byte[] huge = new byte[1024 * 1024 + 512 * 1024];
        huge[0] = (byte) 0xFF;
        huge[1] = (byte) 0xD8;
        Resp hugeResp = uploadAvatar(access, huge, "huge.jpg");
        assertThat(hugeResp.status()).isEqualTo(400);
        assertThat(hugeResp.codeText()).isEqualTo("G0101");

        // 伪类型：PNG 真实内容改 .jpg 后缀
        Resp png = uploadAvatar(access, png(320, 320), "fake.jpg");
        assertThat(png.status()).isEqualTo(400);
        assertThat(png.codeText()).isEqualTo("G0101");

        // 坏图：JPEG 魔数 + 垃圾字节
        byte[] garbage = new byte[64];
        garbage[0] = (byte) 0xFF;
        garbage[1] = (byte) 0xD8;
        garbage[2] = (byte) 0xFF;
        System.arraycopy("junkdata".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0, garbage, 3, 8);
        assertThat(uploadAvatar(access, garbage, "bad.jpg").codeText()).isEqualTo("G0101");

        // 尺寸异常：256×256 / 非正方形
        assertThat(uploadAvatar(access, jpeg(256, 256, 4), "small.jpg").codeText()).isEqualTo("G0101");
        assertThat(uploadAvatar(access, jpeg(320, 640, 5), "rect.jpg").codeText()).isEqualTo("G0101");

        // 缺 file 字段（multipart 但无 part）
        HttpHeaders headers = userHeaders(access);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        Resp noPart = exchangeResp("/me/avatar", HttpMethod.POST, new HttpEntity<>(new LinkedMultiValueMap<String, Object>(), headers));
        assertThat(noPart.status()).isEqualTo(400);
        assertThat(noPart.codeText()).isEqualTo("G0101");

        // 原头像原封不动：字节、标记、版本、单行（无请求泄露/孤立数据）
        assertThat(avatarBytesOrNull(access)).isEqualTo(servedA);
        assertStoredConsistent(userId, MARKER_PREFIX + "1", servedA);
        assertThat(userAvatarMapper.selectById(userId).getVersion()).isEqualTo(1);
        assertThat(sysUserMapper.selectById(userId).getAvatar()).isEqualTo(MARKER_PREFIX + "1");
    }

    // ==================== AV03：鉴权、禁用、隔离、并发不覆盖 ====================

    @Test
    void av03_auth_guard_isolation_and_password_write_keeps_avatar() throws Exception {
        String username = unique("av3");
        long userId = register(username);
        String access = accessOf(username);
        byte[] imgA = jpeg(320, 320, 6);
        assertThat(uploadAvatar(access, imgA, "a.jpg").codeText()).isEqualTo("0");

        // 未登录（无透传身份）：POST/GET/DELETE 一律 401 G0201
        Resp anonUpload = uploadAvatarNoAuth(imgA);
        assertThat(anonUpload.status()).isEqualTo(401);
        assertThat(anonUpload.codeText()).isEqualTo("G0201");
        Resp anonGet = get("/me/avatar");
        assertThat(anonGet.status()).isEqualTo(401);
        assertThat(anonGet.codeText()).isEqualTo("G0201");
        Resp anonDelete = exchangeResp("/me/avatar", HttpMethod.DELETE, new HttpEntity<>(null, new HttpHeaders()));
        assertThat(anonDelete.status()).isEqualTo(401);
        assertThat(anonDelete.codeText()).isEqualTo("G0201");

        // 禁用账号：403 U2102（管理端禁用后上传被守卫拦截）
        String victim = unique("av3dis");
        Resp victimReg = post("/auth/register", Map.of("username", victim, "password", "passw0rd1"));
        long victimId = victimReg.data().get("userId").asLong();
        String victimAccess = accessOf(victim);
        Resp disable = exchangeResp("/admin/users/" + victimId + "/status?status=0", HttpMethod.PUT,
                new HttpEntity<>(null, adminHeaders()));
        assertThat(disable.codeText()).isEqualTo("0");
        Resp victimUpload = uploadAvatar(victimAccess, jpeg(320, 320, 7), "v.jpg");
        assertThat(victimUpload.status()).isEqualTo(403);
        assertThat(victimUpload.codeText()).isEqualTo("U2102");
        assertThat(userAvatarMapper.selectById(victimId)).as("禁用账号不得产生头像行").isNull();

        // 身份隔离：两人各持其图；B 删除不动 A
        String userB = unique("av3b");
        long userBId = register(userB);
        String accessB = accessOf(userB);
        byte[] imgB = jpeg(320, 320, 8);
        assertThat(uploadAvatar(accessB, imgB, "b.jpg").codeText()).isEqualTo("0");
        byte[] servedA = avatarBytesOrNull(access);
        byte[] servedB = avatarBytesOrNull(accessB);
        assertThat(servedA).isNotNull();
        assertThat(servedB).isNotNull();
        assertThat(servedB).as("A/B 图片内容不同（身份隔离）").isNotEqualTo(servedA);
        assertThat(deleteAvatar(accessB).codeText()).isEqualTo("0");
        assertThat(avatarBytesOrNull(accessB)).isNull();
        assertThat(sysUserMapper.selectById(userId).getAvatar()).as("B 删除不影响 A 标记").isEqualTo(MARKER_PREFIX + "1");
        assertThat(avatarBytesOrNull(access)).isEqualTo(servedA);
        assertThat(userBId).isPositive();

        // A7 改密后头像原样（目标列更新不覆盖已有头像）
        Resp pwd = putJson("/me/password", access, Map.of("oldPassword", "passw0rd1", "newPassword", "new-pass1"));
        assertThat(pwd.codeText()).isEqualTo("0");
        assertThat(sysUserMapper.selectById(userId).getAvatar()).isEqualTo(MARKER_PREFIX + "1");
        assertThat(avatarBytesOrNull(access)).isEqualTo(servedA);
        assertThat(userAvatarMapper.selectById(userId).getVersion()).isEqualTo(1);
    }

    @Test
    void av03_concurrent_profile_write_never_clobbers_avatar_upload() throws Exception {
        String username = unique("av3race");
        long userId = register(username);
        String access = accessOf(username);

        int rounds = 8;
        for (int r = 0; r < rounds; r++) {
            final int round = r;
            byte[] img = jpeg(320, 320, 100 + round);
            CyclicBarrier barrier = new CyclicBarrier(2);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Resp> uploadFuture = pool.submit(() -> {
                    barrier.await();
                    return uploadAvatar(access, img, "r" + round + ".jpg");
                });
                Future<Resp> renameFuture = pool.submit(() -> {
                    barrier.await();
                    return putJson("/me", access, Map.of("nickname", "并发改名" + round));
                });
                Resp upload = uploadFuture.get();
                Resp rename = renameFuture.get();
                assertThat(upload.status()).as("第 %d 轮上传成功", r).isEqualTo(200);
                assertThat(rename.status()).as("第 %d 轮改名成功", r).isEqualTo(200);
            } finally {
                pool.shutdownNow();
            }
            // 双写均提交：头像标记与图片必须同时健在（资料写不覆盖头像），昵称为本轮值
            assertThat(sysUserMapper.selectById(userId).getAvatar()).startsWith(MARKER_PREFIX);
            assertThat(userAvatarMapper.selectById(userId)).isNotNull();
            assertThat(avatarBytesOrNull(access)).isNotNull();
            assertThat(sysUserMapper.selectById(userId).getNickname()).isEqualTo("并发改名" + r);
        }
    }

    // ==================== AV04：恢复默认幂等 ====================

    @Test
    void av04_delete_is_idempotent_and_restores_default() throws Exception {
        String username = unique("av4");
        long userId = register(username);
        String access = accessOf(username);
        assertThat(uploadAvatar(access, jpeg(320, 320, 9), "a.jpg").codeText()).isEqualTo("0");

        // 取消不变为前端语义；确认删除：MeVO.avatar 清空、行删除、标记清空
        Resp del = deleteAvatar(access);
        assertThat(del.status()).isEqualTo(200);
        assertThat(del.codeText()).isEqualTo("0");
        assertThat(del.data().get("avatar").isNull()).as("MeVO.avatar 已清空").isTrue();
        assertThat(avatarBytesOrNull(access)).isNull();
        assertStoredConsistent(userId, null, null);

        // 重复删除：幂等成功（空态保持）
        Resp delAgain = deleteAvatar(access);
        assertThat(delAgain.status()).isEqualTo(200);
        assertThat(delAgain.codeText()).isEqualTo("0");
        assertThat(delAgain.data().get("avatar").isNull()).isTrue();
        assertStoredConsistent(userId, null, null);

        // 删除后重传：版本回到 1（全新行），标记一致
        assertThat(uploadAvatar(access, jpeg(320, 320, 10), "c.jpg").data().get("avatar").asText())
                .isEqualTo(MARKER_PREFIX + "1");
        assertThat(avatarBytesOrNull(access)).isNotNull();
        assertThat(userAvatarMapper.selectById(userId).getVersion()).isEqualTo(1);

        // 删除后重传的新 access（重登/刷新场景）读到同一图片
        String reAccess = accessOf(username);
        assertThat(avatarBytesOrNull(reAccess)).isNotNull();
        assertThat(sysUserMapper.selectById(userId).getAvatar()).isEqualTo(MARKER_PREFIX + "1");
    }
}
