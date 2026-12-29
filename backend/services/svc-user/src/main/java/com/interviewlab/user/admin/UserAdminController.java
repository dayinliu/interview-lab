package com.interviewlab.user.admin;

import com.interviewlab.common.security.UserContext;
import com.interviewlab.common.security.UserPrincipal;
import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import com.interviewlab.common.web.PageReq;
import com.interviewlab.common.web.PageVO;
import com.interviewlab.common.web.Result;
import com.interviewlab.user.controller.HttpRequests;
import com.interviewlab.user.dto.AdminPasswordReq;
import com.interviewlab.user.dto.UserAdminVO;
import com.interviewlab.user.service.UserAdminService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端用户管理（05 §5.4.1 A12~A15，ADMIN 档）。
 * 网关 RoleCheck 强制 + 服务端二次校验（05 §2）；直连绕过网关无透传身份 → 403 O2101。
 */
@RestController
@RequestMapping("/admin/users")
@Validated   // query 参数约束（@Size）经方法级校验生效，违规 ConstraintViolationException → 400 G0101
public class UserAdminController {

    private final UserAdminService userAdminService;

    public UserAdminController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    /** A12 分页列表：`PageReq&keyword&status?` → `PageVO<UserAdminVO>`（@Valid 使 @Min/@Max 生效）。 */
    @GetMapping
    public Result<PageVO<UserAdminVO>> page(@Valid PageReq pageReq,
                                            @RequestParam(required = false)
                                            @Size(max = 50, message = "keyword 最长 50 字") String keyword,
                                            @RequestParam(required = false) Integer status) {
        requireAdmin();
        return Result.ok(userAdminService.page(pageReq, keyword, status));
    }

    /** A13 启用/禁用：`PUT /{id}/status?status=0|1` → null（U3101）。 */
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(@PathVariable long id,
                                     @RequestParam Integer status,
                                     HttpServletRequest request) {
        UserPrincipal actor = requireAdmin();
        userAdminService.updateStatus(actor.userId(), actor.username(), id, status,
                HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** A14 角色调整：`PUT /{id}/role?role=USER|ADMIN` → null（U3101）。 */
    @PutMapping("/{id}/role")
    public Result<Void> updateRole(@PathVariable long id,
                                   @RequestParam String role,
                                   HttpServletRequest request) {
        UserPrincipal actor = requireAdmin();
        userAdminService.updateRole(actor.userId(), actor.username(), id, role,
                HttpRequests.clientIp(request));
        return Result.ok();
    }

    /** A15 重置密码：`{password}` → null（U1102/U3101）。 */
    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@PathVariable long id,
                                      @Valid @RequestBody AdminPasswordReq req,
                                      HttpServletRequest request) {
        UserPrincipal actor = requireAdmin();
        userAdminService.resetPassword(actor.userId(), actor.username(), id, req.password(),
                HttpRequests.clientIp(request));
        return Result.ok();
    }

    private static UserPrincipal requireAdmin() {
        UserPrincipal principal = UserContext.get();
        if (principal == null || !principal.isAdmin()) {
            // 服务端二次校验（05 §2 矩阵「服务端二次校验」），与网关 O2101 同码
            throw new BizException(ErrorCode.O2101);
        }
        return principal;
    }
}
