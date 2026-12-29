package com.interviewlab.user.controller;

import com.interviewlab.common.web.Result;
import com.interviewlab.user.dto.LoginReq;
import com.interviewlab.user.dto.LoginVO;
import com.interviewlab.user.dto.RefreshVO;
import com.interviewlab.user.dto.RegisterReq;
import com.interviewlab.user.dto.RegisterVO;
import com.interviewlab.user.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号认证（05 §5.4.1 A1~A4，前缀 /api/user 经网关 StripPrefix=2 → /auth/**）。
 * A1/A2/A3 为匿名（05 §2 矩阵），A4 需登录（网关注入透传头）。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** A1 注册：`{username,password,nickname?}` → `{userId}`（IP 限流 U5101，rev-arch R1 F-ARCH-02a 接线）。 */
    @PostMapping("/register")
    public Result<RegisterVO> register(@Valid @RequestBody RegisterReq req, HttpServletRequest request) {
        return Result.ok(new RegisterVO(authService.register(req, HttpRequests.clientIp(request))));
    }

    /** A2 账密登录：`{username,password}` → `{accessToken,refreshToken,expiresIn,user}`。 */
    @PostMapping("/login")
    public Result<LoginVO> login(@RequestBody LoginReq req, HttpServletRequest request) {
        return Result.ok(authService.login(req, HttpRequests.clientIp(request), HttpRequests.userAgent(request)));
    }

    /** A3 刷新（Bearer refresh，一次性消费）→ `{accessToken,expiresIn}`。 */
    @PostMapping("/refresh")
    public Result<RefreshVO> refresh(@RequestHeader(value = "Authorization", required = false) String authorization) {
        return Result.ok(authService.refresh(authorization));
    }

    /** A4 退出：当前 access jti 与同会话 refresh jti 落黑名单（gateway 读后 401）。 */
    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        authService.logout(authorization);
        return Result.ok();
    }
}
