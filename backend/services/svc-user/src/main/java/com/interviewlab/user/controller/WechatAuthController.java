package com.interviewlab.user.controller;

import com.interviewlab.common.web.Result;
import com.interviewlab.user.dto.QrcodeVO;
import com.interviewlab.user.dto.WechatConfigVO;
import com.interviewlab.user.dto.WechatConfirmVO;
import com.interviewlab.user.dto.WechatStatusVO;
import com.interviewlab.user.service.WechatMockService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 微信扫码 mock 登录（05 §5.4.1 A8~A11，匿名档，前缀 /api/user → /auth/wechat）。
 * mock 关闭时 A9/A11 → 403 U2104（A8 用于前端隐藏入口，A10 自然 EXPIRED）。
 */
@RestController
@RequestMapping("/auth/wechat")
public class WechatAuthController {

    private final WechatMockService wechatMockService;

    public WechatAuthController(WechatMockService wechatMockService) {
        this.wechatMockService = wechatMockService;
    }

    /** A8 配置查询：`{mockEnabled}`。 */
    @GetMapping("/config")
    public Result<WechatConfigVO> config() {
        return Result.ok(new WechatConfigVO(wechatMockService.mockEnabled()));
    }

    /** A9 生成二维码：`{ticket,qrcodeContent,expireInSeconds}`。 */
    @PostMapping("/qrcode")
    public Result<QrcodeVO> qrcode() {
        return Result.ok(wechatMockService.createQrcode());
    }

    /** A10 轮询状态：`{state,token?,user?}`（CONFIRMED 取走即删）。 */
    @GetMapping("/status")
    public Result<WechatStatusVO> status(@RequestParam("ticket") String ticket) {
        return Result.ok(wechatMockService.status(ticket));
    }

    /** A11 mock 确认（模拟扫码+授权一步到位）：`{state}`。 */
    @PostMapping("/mock/confirm")
    public Result<WechatConfirmVO> mockConfirm(@RequestParam("ticket") String ticket) {
        return Result.ok(wechatMockService.mockConfirm(ticket));
    }
}
