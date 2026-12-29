package com.interviewlab.user.controller;

import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.Result;
import com.interviewlab.user.dto.AvatarImageVO;
import com.interviewlab.user.dto.ChangePasswordReq;
import com.interviewlab.user.dto.MeVO;
import com.interviewlab.user.dto.UpdateMeReq;
import com.interviewlab.user.service.AvatarService;
import com.interviewlab.user.service.MeService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/**
 * 当前用户资料（05 §5.4.1 A5~A7，登录档）+ v2 头像接口增量（docs/v2/头像接口增量.md）。
 * 身份取网关透传头（02 §4）；直连绕过网关（无透传头）一律 401 G0201，与网关未认证语义一致。
 * 经网关路径为 /api/user/me/avatar（StripPrefix=2）。
 */
@RestController
@RequestMapping("/me")
public class MeController {

    private final MeService meService;
    private final AvatarService avatarService;

    public MeController(MeService meService, AvatarService avatarService) {
        this.meService = meService;
        this.avatarService = avatarService;
    }

    /** A5 当前用户：`{id,username,nickname,role,avatar,createdAt,lastLoginAt}`。 */
    @GetMapping
    public Result<MeVO> me() {
        return Result.ok(meService.me(requireUserId()));
    }

    /** A6 更新资料：`{nickname?,avatar?}` → 同 A5。 */
    @PutMapping
    public Result<MeVO> updateMe(@Valid @RequestBody UpdateMeReq req) {
        return Result.ok(meService.updateMe(requireUserId(), req));
    }

    /** A7 修改密码：`{oldPassword,newPassword}` → null（U2101/U1102）。 */
    @PutMapping("/password")
    public Result<Void> changePassword(@RequestBody ChangePasswordReq req) {
        meService.changePassword(requireUserId(), req);
        return Result.ok();
    }

    // ==================== v2 头像接口增量 ====================

    /**
     * 上传头像：multipart {@code file} 字段（服务端校验真实 JPEG、320×320、≤512KiB，
     * 重编码去元数据），事务内覆盖 user_avatar 并同步 sys_user.avatar 为
     * {@code /api/user/me/avatar?v=版本}，返回 MeVO。
     */
    @PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<MeVO> uploadAvatar(@RequestParam("file") MultipartFile file) {
        return Result.ok(avatarService.upload(requireUserId(), file));
    }

    /**
     * 读取本人头像 data：{@code {imageBase64:string}}（裸 JPEG Base64，无 data URL 前缀）
     * 或 null（无头像）。{@code Cache-Control: no-store}，客户端凭 A5 的版本参数变更刷新。
     */
    @GetMapping("/avatar")
    public ResponseEntity<Result<AvatarImageVO>> avatar() {
        AvatarImageVO data = avatarService.image(requireUserId());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(data));
    }

    /** 恢复默认头像：幂等删除本人图片并清空 avatar 引用（空头像前端回退首字），返回 MeVO。 */
    @DeleteMapping("/avatar")
    public Result<MeVO> resetAvatar() {
        return Result.ok(avatarService.reset(requireUserId()));
    }

    /**
     * 头像上传的 multipart 边界（越 1MB 容器上限 / file 字段缺失 / 表单畸形）→ 400 G0101：
     * 服务本地处理避免误入兜底 500 G9901（注册表内参数错误口径，与 MissingServletRequestParameter 同类）。
     */
    @ExceptionHandler({MaxUploadSizeExceededException.class, MultipartException.class,
            MissingServletRequestPartException.class})
    public ResponseEntity<Result<Object>> avatarMultipartBoundary() {
        return ResponseEntity.status(ErrorCode.G0101.getHttpStatus())
                .body(Result.fail(ErrorCode.G0101,
                        "头像上传不合法：需 multipart file 字段且为 320×320 JPEG ≤512KiB"));
    }

    private static long requireUserId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            // 无网关透传身份：直连服务（未过网关 JWT 校验）按未认证处理
            throw new BizException(ErrorCode.G0201);
        }
        return userId;
    }
}
