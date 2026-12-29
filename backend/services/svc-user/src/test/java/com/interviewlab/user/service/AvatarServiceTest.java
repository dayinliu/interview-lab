package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.dto.AvatarImageVO;
import com.interviewlab.user.dto.MeVO;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.entity.UserAvatar;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserAvatarMapper;
import com.interviewlab.user.support.LambdaTableInfoSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * v2 头像接口增量（AV01~04 服务端语义）：
 * 校验管线（伪类型/超限/尺寸异常/坏图 G0101）、真实 JPEG 重编码去元数据、
 * 事务内 ODKU 覆盖 + sys_user.avatar 版本标记、GET Base64 裸内容、DELETE 幂等，
 * 及 requireValidUser 守卫（U3101/U2102）。
 */
class AvatarServiceTest {

    private UserAvatarMapper userAvatarMapper;
    private SysUserMapper sysUserMapper;
    private AvatarService avatarService;

    @BeforeAll
    static void initLambdaColumnCache() {
        LambdaTableInfoSupport.initUserEntities();
    }

    @BeforeEach
    void setUp() {
        userAvatarMapper = Mockito.mock(UserAvatarMapper.class);
        sysUserMapper = Mockito.mock(SysUserMapper.class);
        MeService meService = new MeService(sysUserMapper, Mockito.mock(PasswordEncoder.class), new AccountPolicy());
        avatarService = new AvatarService(userAvatarMapper, sysUserMapper, meService);
        // 默认有效账号（校验管线在 requireValidUser 之后执行）；U3101/U2102 用例内改桩
        given(sysUserMapper.selectById(7L)).willReturn(user());
    }

    private SysUser user() {
        SysUser user = new SysUser();
        user.setId(7L);
        user.setUsername("alice");
        user.setNickname("Alice");
        user.setRole("USER");
        user.setStatus(1);
        user.setPassword("$2a$10$hash");
        user.setCreatedAt(LocalDateTime.of(2026, 1, 1, 9, 0));
        return user;
    }

    private UserAvatar storedRow(int version) {
        UserAvatar row = new UserAvatar();
        row.setUserId(7L);
        row.setJpeg(jpeg(320, 320));
        row.setVersion(version);
        return row;
    }

    // ==================== 夹具：真实 JPEG 生成（测试运行期合成） ====================

    /** 运行期合成 w×h JPEG；withMetadata 时在 SOI 后插入 APP1 段模拟 EXIF 元数据。 */
    static byte[] jpeg(int w, int h, boolean withMetadata) {
        try {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    img.setRGB(x, y, ((x * 7) % 256 << 16) | ((y * 11) % 256 << 8) | ((x + y) % 256));
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, "jpg", out)) {
                throw new IllegalStateException("no jpeg writer");
            }
            byte[] base = out.toByteArray();
            if (!withMetadata) {
                return base;
            }
            byte[] payload = "ExifMetaIncognitoPayloadAvatarIncrement".getBytes(StandardCharsets.US_ASCII);
            byte[] merged = new byte[base.length + 4 + payload.length];
            System.arraycopy(base, 0, merged, 0, 2);                 // SOI FF D8
            int segLen = payload.length + 2;
            merged[2] = (byte) 0xFF;
            merged[3] = (byte) 0xE1;                                 // APP1
            merged[4] = (byte) (segLen >> 8);
            merged[5] = (byte) segLen;
            System.arraycopy(payload, 0, merged, 6, payload.length);
            System.arraycopy(base, 2, merged, 6 + payload.length, base.length - 2);
            return merged;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] jpeg(int w, int h) {
        return jpeg(w, h, false);
    }

    private MockMultipartFile upload(byte[] bytes) {
        return new MockMultipartFile("file", "avatar.jpg", "image/jpeg", bytes);
    }

    @SuppressWarnings("unchecked")
    private String capturedAvatarSet() {
        ArgumentCaptor<Wrapper<SysUser>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(sysUserMapper).update(isNull(), captor.capture());
        return ((LambdaUpdateWrapper<SysUser>) captor.getValue()).getSqlSet();
    }

    // ==================== AV01 上传：成功路径与版本标记 ====================

    @Test
    void upload_should_store_normalized_jpeg_and_write_version_marker() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        given(userAvatarMapper.selectById(7L)).willReturn(storedRow(1));

        avatarService.upload(7L, upload(jpeg(320, 320, true)));

        // ODKU 覆盖：本人 user_id + 非空 jpeg
        ArgumentCaptor<byte[]> jpegCaptor = ArgumentCaptor.forClass(byte[].class);
        verify(userAvatarMapper).upsertOverIncrement(eq(7L), jpegCaptor.capture());
        assertThat(jpegCaptor.getValue()).isNotEmpty();
        // 元数据被重编码剥离：规范化输出不含注入的 APP1 载荷
        assertThat(new String(jpegCaptor.getValue(), StandardCharsets.ISO_8859_1))
                .doesNotContain("ExifMetaIncognitoPayload");
        // 规范化输出仍为 320×320 真实 JPEG
        assertThat(AvatarService.jpegSize(jpegCaptor.getValue())).containsExactly(320, 320);

        // sys_user.avatar 版本标记（目标列更新，只写 avatar 列）
        given(userAvatarMapper.selectById(7L)).willReturn(storedRow(3));
        avatarService.upload(7L, upload(jpeg(320, 320)));

        ArgumentCaptor<Wrapper<SysUser>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(sysUserMapper, Mockito.times(2)).update(isNull(), captor.capture());
        assertThat(((LambdaUpdateWrapper<SysUser>) captor.getAllValues().get(0)).getSqlSet()).contains("avatar");
        assertThat(((LambdaUpdateWrapper<SysUser>) captor.getAllValues().get(1)).getSqlSet())
                .contains("avatar")
                .doesNotContain("nickname").doesNotContain("password");
        // 每次上传 2 次 selectById（requireValidUser + me() 重载 VO），两次上传共 4 次
        verify(sysUserMapper, Mockito.times(4)).selectById(7L);
    }

    @Test
    void upload_should_return_mevo_with_marker_of_current_version() {
        SysUser withMarker = user();
        withMarker.setAvatar("/api/user/me/avatar?v=2");
        given(sysUserMapper.selectById(7L)).willReturn(user(), withMarker);
        given(userAvatarMapper.selectById(7L)).willReturn(storedRow(2));

        MeVO vo = avatarService.upload(7L, upload(jpeg(320, 320)));

        assertThat(vo.avatar()).isEqualTo("/api/user/me/avatar?v=2");
        assertThat(vo.username()).isEqualTo("alice");
    }

    // ==================== AV02 拒绝矩阵：G0101，无写入 ====================

    @Test
    void upload_should_reject_null_or_empty_file_g0101() {
        assertThatThrownBy(() -> avatarService.upload(7L, null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> avatarService.upload(7L, new MockMultipartFile("file", "a.jpg", "image/jpeg", new byte[0])))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> avatarService.upload(7L, brokenReadFile()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        verify(userAvatarMapper, never()).upsertOverIncrement(anyLong(), any());
    }

    private MultipartFile brokenReadFile() {
        return new MultipartFile() {
            @Override
            public String getName() {
                return "file";
            }

            @Override
            public String getOriginalFilename() {
                return "a.jpg";
            }

            @Override
            public String getContentType() {
                return "image/jpeg";
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public long getSize() {
                return 10;
            }

            @Override
            public byte[] getBytes() throws IOException {
                throw new IOException("boom");
            }

            @Override
            public java.io.InputStream getInputStream() {
                return new java.io.ByteArrayInputStream(new byte[10]);
            }

            @Override
            public void transferTo(java.io.File dest) {
            }
        };
    }

    @Test
    void upload_should_reject_over_512kib_g0101() {
        byte[] valid = jpeg(320, 320);
        byte[] oversize = Arrays.copyOf(valid, valid.length + AvatarService.MAX_JPEG_BYTES + 1);
        assertThatThrownBy(() -> avatarService.upload(7L, upload(oversize)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        verify(userAvatarMapper, never()).upsertOverIncrement(anyLong(), any());
    }

    @Test
    void upload_should_reject_fake_type_png_g0101() {
        // 伪类型：PNG 真实内容改 .jpg 后缀——魔数不符即拒（G0101）
        assertThatThrownBy(() -> avatarService.upload(7L, upload(png(320, 320))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        // 坏图：JPEG 魔数 + 随后垃圾字节
        byte[] garbage = new byte[64];
        garbage[0] = (byte) 0xFF;
        garbage[1] = (byte) 0xD8;
        garbage[2] = (byte) 0xFF;
        System.arraycopy("junkdata".getBytes(StandardCharsets.US_ASCII), 0, garbage, 3, 8);
        assertThatThrownBy(() -> avatarService.upload(7L, upload(garbage)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        // 尺寸异常：256×256 / 非正方形 320×640
        assertThatThrownBy(() -> avatarService.upload(7L, upload(jpeg(256, 256))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        assertThatThrownBy(() -> avatarService.upload(7L, upload(jpeg(320, 640))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.G0101));
        verify(userAvatarMapper, never()).upsertOverIncrement(anyLong(), any());
        verify(sysUserMapper, never()).update(isNull(), any());
    }

    private byte[] png(int w, int h) {
        try {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, "png", out)) {
                throw new IllegalStateException("no png writer");
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void jpegSize_should_reject_illegal_stream_shapes() {
        byte[] sosFirst = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xDA, 0x00, 0x02, 0x00, 0x00};
        assertThat(AvatarService.jpegSize(sosFirst)).isNull();
        byte[] notJpeg = "plain".getBytes(StandardCharsets.US_ASCII);
        assertThat(AvatarService.jpegSize(notJpeg)).isNull();
        assertThat(AvatarService.jpegSize(new byte[]{(byte) 0xFF, (byte) 0xD8})).isNull();
    }

    // ==================== 守卫：U3101/U2102（AV03 禁用账号） ====================

    @Test
    void upload_should_reject_missing_user_u3101_and_disabled_u2102() {
        given(sysUserMapper.selectById(7L)).willReturn(null);
        assertThatThrownBy(() -> avatarService.upload(7L, upload(jpeg(320, 320))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U3101));

        SysUser disabled = user();
        disabled.setStatus(0);
        given(sysUserMapper.selectById(7L)).willReturn(disabled);
        assertThatThrownBy(() -> avatarService.upload(7L, upload(jpeg(320, 320))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
        assertThatThrownBy(() -> avatarService.image(7L))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
        assertThatThrownBy(() -> avatarService.reset(7L))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.U2102));
        verify(userAvatarMapper, never()).upsertOverIncrement(anyLong(), any());
    }

    // ==================== AV02 GET：裸 JPEG Base64，无头像 data null ====================

    @Test
    void image_should_return_bare_base64_without_data_url_prefix() {
        byte[] stored = jpeg(320, 320);
        UserAvatar row = new UserAvatar();
        row.setUserId(7L);
        row.setJpeg(stored);
        row.setVersion(1);
        given(sysUserMapper.selectById(7L)).willReturn(user());
        given(userAvatarMapper.selectById(7L)).willReturn(row);

        AvatarImageVO vo = avatarService.image(7L);

        assertThat(vo.imageBase64()).doesNotStartWith("data:");
        assertThat(Base64.getDecoder().decode(vo.imageBase64())).isEqualTo(stored);
    }

    @Test
    void image_should_return_null_when_no_avatar() {
        given(sysUserMapper.selectById(7L)).willReturn(user());
        given(userAvatarMapper.selectById(7L)).willReturn(null);
        assertThat(avatarService.image(7L)).isNull();
    }

    // ==================== AV04 DELETE：幂等恢复默认 ====================

    @Test
    void reset_should_delete_row_and_clear_avatar_reference() {
        SysUser cleared = user();
        cleared.setAvatar(null);
        given(sysUserMapper.selectById(7L)).willReturn(user(), cleared);
        given(userAvatarMapper.deleteById(7L)).willReturn(1);

        MeVO vo = avatarService.reset(7L);

        assertThat(vo.avatar()).isNull();
        verify(userAvatarMapper).deleteById(7L);
        assertThat(capturedAvatarSet()).as("清空引用也只写 avatar 目标列").contains("avatar");
    }

    @Test
    void reset_should_stay_idempotent_when_no_row_exists() {
        SysUser cleared = user();
        cleared.setAvatar(null);
        given(sysUserMapper.selectById(7L)).willReturn(user(), cleared);
        given(userAvatarMapper.deleteById(7L)).willReturn(0);

        MeVO vo = avatarService.reset(7L);

        assertThat(vo.avatar()).isNull();
        verify(userAvatarMapper).deleteById(7L);
    }
}
