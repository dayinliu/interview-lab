package com.interviewlab.user.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.user.dto.AvatarImageVO;
import com.interviewlab.user.dto.MeVO;
import com.interviewlab.user.entity.SysUser;
import com.interviewlab.user.entity.UserAvatar;
import com.interviewlab.user.mapper.SysUserMapper;
import com.interviewlab.user.mapper.UserAvatarMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

/**
 * v2 个人中心头像（docs/v2/头像接口增量.md）：POST/GET/DELETE /me/avatar。
 *
 * <p>身份取 {@link com.interviewlab.common.security.UserContext}（网关透传）并在服务端核验账号有效性
 * （复用 {@code MeService.requireValidUser}：不存在 U3101、禁用 U2102），所有操作只作用本人——
 * 不接受客户端提供的用户 ID/路径/远程地址，服务端无远程抓取。</p>
 *
 * <p>写路径事务语义：{@code user_avatar} 覆盖（ODKU version+1）与 {@code sys_user.avatar}
 * 标记回写在同一事务内，任一失败整体回滚（上传失败不留孤立行/悬空标记）。
 * 校验管线（先尺寸后解码，防解码炸弹）：字节量 ≤512KiB → 真实 JPEG 魔数 → SOF 尺寸
 * 必须 320×320 → 解码 → 重编码去元数据 → 规范化结果仍 ≤512KiB，全部注册表内参数错误 G0101。</p>
 */
@Service
public class AvatarService {

    private static final Logger log = LoggerFactory.getLogger(AvatarService.class);

    /** 上传字节量硬上限：规范化后 JPEG ≤512KiB（设计约定，超限 G0101）。 */
    static final int MAX_JPEG_BYTES = 512 * 1024;

    /** 服务端强制正方形尺寸（前端 canvas 导出口径）：必须 320×320。 */
    static final int REQUIRED_SIZE = 320;

    /** sys_user.avatar 引用标记前缀（网关路径 + 版本参数，客户端凭版本变更刷新）。 */
    static final String AVATAR_MARKER_PREFIX = "/api/user/me/avatar?v=";

    private final UserAvatarMapper userAvatarMapper;
    private final SysUserMapper sysUserMapper;
    private final MeService meService;

    public AvatarService(UserAvatarMapper userAvatarMapper, SysUserMapper sysUserMapper, MeService meService) {
        this.userAvatarMapper = userAvatarMapper;
        this.sysUserMapper = sysUserMapper;
        this.meService = meService;
    }

    /** POST /me/avatar：核验→规范化→事务内 ODKU 覆盖 + 标记回写，返回更新后 MeVO。 */
    @Transactional
    public MeVO upload(long userId, MultipartFile file) {
        meService.requireValidUser(userId);
        byte[] jpeg = normalize(requireBytes(file));
        userAvatarMapper.upsertOverIncrement(userId, jpeg);
        // ODKU 冲突更新持有该行排他锁直至事务提交：同账号并发覆盖在锁上排队，
        // 此处读到的 version 即本事务写入值（单调递增，无丢失更新）
        UserAvatar row = userAvatarMapper.selectById(userId);
        int version = row != null ? row.getVersion() : 1;
        String marker = AVATAR_MARKER_PREFIX + version;
        // 目标列更新（仅 avatar 列），不整行回写——防覆盖并发资料/密码写入
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, userId)
                .set(SysUser::getAvatar, marker));
        log.info("[Avatar] userId={} 头像已更新 version={}", userId, version);
        return meService.me(userId);
    }

    /** GET /me/avatar 的 data：无头像返回 null（envelope data null），有则 {imageBase64}（裸 JPEG Base64）。 */
    public AvatarImageVO image(long userId) {
        meService.requireValidUser(userId);
        UserAvatar row = userAvatarMapper.selectById(userId);
        return row == null ? null : new AvatarImageVO(Base64.getEncoder().encodeToString(row.getJpeg()));
    }

    /** DELETE /me/avatar：幂等删除本人图片并清空 avatar 引用（重复删除同一空态），返回更新后 MeVO。 */
    @Transactional
    public MeVO reset(long userId) {
        meService.requireValidUser(userId);
        userAvatarMapper.deleteById(userId);
        // 目标列更新置 NULL（不整行回写），空头像前端回退首字
        sysUserMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, userId)
                .set(SysUser::getAvatar, null));
        log.info("[Avatar] userId={} 头像已恢复默认", userId);
        return meService.me(userId);
    }

    // ==================== 校验与规范化（纯函数，单测直测） ====================

    /** multipart file 读取：缺失/空/读失败均为 G0101（注册表内参数错误）。 */
    static byte[] requireBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.G0101, "头像文件缺失或为空");
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new BizException(ErrorCode.G0101, "头像文件读取失败");
        }
    }

    /**
     * 规范化管线：≤512KiB → 真实 JPEG 魔数 → SOF 尺寸（先读尺寸再解码）→ 解码 →
     * 重编码去元数据 → 结果仍 ≤512KiB。任何一步不符即 G0101，上传失败事务回滚。
     */
    static byte[] normalize(byte[] raw) {
        if (raw == null || raw.length > MAX_JPEG_BYTES) {
            throw new BizException(ErrorCode.G0101, "头像文件超过 512KiB 上限");
        }
        if (raw.length < 4 || (raw[0] & 0xFF) != 0xFF || (raw[1] & 0xFF) != 0xD8 || (raw[2] & 0xFF) != 0xFF) {
            // 伪类型（改后缀的 PNG/GIF 等）与坏图统一 G0101
            throw new BizException(ErrorCode.G0101, "头像必须是真实 JPEG 图片");
        }
        int[] size = jpegSize(raw);
        if (size == null || size[0] != REQUIRED_SIZE || size[1] != REQUIRED_SIZE) {
            // 尺寸异常（含非正方形）：不解码像素直接拒绝
            throw new BizException(ErrorCode.G0101, "头像必须是 320×320 的正方形图片");
        }
        BufferedImage decoded;
        try {
            decoded = ImageIO.read(new ByteArrayInputStream(raw));
        } catch (IOException | RuntimeException e) {
            throw new BizException(ErrorCode.G0101, "头像解码失败");
        }
        if (decoded == null || decoded.getWidth() != REQUIRED_SIZE || decoded.getHeight() != REQUIRED_SIZE) {
            throw new BizException(ErrorCode.G0101, "头像必须是 320×320 的正方形图片");
        }
        byte[] normalized = reencodeJpeg(decoded);
        if (normalized == null || normalized.length > MAX_JPEG_BYTES) {
            throw new BizException(ErrorCode.G0101, "头像规范化后超过 512KiB 上限");
        }
        return normalized;
    }

    /**
     * JPEG 段解析取 SOF 宽高（不解码像素）：返回 {@code {width,height}}；
     * 流结构非法 / SOS 前未见 SOF 返回 {@code null}。跳过 APPn/COM 等带长度段（元数据不参与判定）。
     */
    static int[] jpegSize(byte[] jpeg) {
        int i = 2;                       // 跳过 SOI FF D8
        int n = jpeg.length;
        while (i + 2 <= n) {
            if ((jpeg[i] & 0xFF) != 0xFF) {
                return null;             // 段前必须 0xFF
            }
            while (i < n && (jpeg[i] & 0xFF) == 0xFF) {
                i++;                     // 跳过填充 0xFF
            }
            if (i >= n) {
                return null;
            }
            int marker = jpeg[i] & 0xFF;
            i++;
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;                // TEM/RST：无长度字段
            }
            if (i + 2 > n) {
                return null;
            }
            int segLen = ((jpeg[i] & 0xFF) << 8) | (jpeg[i + 1] & 0xFF);
            if (segLen < 2) {
                return null;
            }
            boolean isSof = marker >= 0xC0 && marker <= 0xCF
                    && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;   // DHT/JPG/DAC 非 SOF
            if (isSof) {
                // SOF 载荷：P(1) Y(2) X(2)，自长度字段首字节起偏移 3~6
                if (i + 7 > n) {
                    return null;
                }
                int height = ((jpeg[i + 3] & 0xFF) << 8) | (jpeg[i + 4] & 0xFF);
                int width = ((jpeg[i + 5] & 0xFF) << 8) | (jpeg[i + 6] & 0xFF);
                return new int[]{width, height};
            }
            if (marker == 0xDA) {
                return null;             // SOS 前未见 SOF：尺寸未知即不可信
            }
            i += segLen;                 // 长度字段含自身 2 字节，跳过整段
        }
        return null;
    }

    /** 重编码去元数据：统一转 TYPE_INT_RGB 后经 ImageIO 仅写最小 JPEG 流（原 APPn/EXIF/注释全丢弃）。 */
    private static byte[] reencodeJpeg(BufferedImage image) {
        BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = rgb.createGraphics();
        try {
            g.drawImage(image, 0, 0, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(rgb, "jpg", out)) {
                return null;
            }
        } catch (IOException e) {
            throw new BizException(ErrorCode.G0101, "头像重编码失败");
        }
        return out.toByteArray();
    }
}
