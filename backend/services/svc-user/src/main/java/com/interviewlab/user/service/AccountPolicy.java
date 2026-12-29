package com.interviewlab.user.service;

import com.interviewlab.common.web.BizException;
import com.interviewlab.common.web.ErrorCode;
import org.springframework.stereotype.Component;

/**
 * 账号策略（03 §3.4 U1101/U1102 的判定口径）：
 *
 * <ul>
 *   <li><b>U1101 用户名或密码不符合要求</b>（05 契约仅 A1 注册场景特有码）：
 *       username 长度 4~50 且不含空白字符；password 长度 6~50 且不含空白字符；</li>
 *   <li><b>U1102 密码强度不足</b>：password 长度 ≥8 且同时包含字母与数字。</li>
 * </ul>
 *
 * <p>改密（A7）/管理端重置（A15）的密码维度<b>统一抛 U1102</b>（qual R1 方案②，对照 05
 * 契约特有码列——A7/A15 无 U1101）；U1101 仅注册（A1）场景专用。登录（A2）不执行本策略
 * （防枚举，直接走凭证比对）；1.0 迁入老账号不受新策略约束（BCrypt 密文原样兼容，04 §6.1）。</p>
 */
@Component
public class AccountPolicy {

    public static final int USERNAME_MIN = 4;
    public static final int USERNAME_MAX = 50;
    public static final int PASSWORD_MIN = 6;
    public static final int PASSWORD_MAX = 50;
    public static final int PASSWORD_STRENGTH_MIN = 8;

    /** 注册入口：username 格式（U1101）→ password 格式（U1101）→ 强度（U1102）。 */
    public void checkForRegister(String username, String password) {
        checkUsername(username);
        checkPasswordFormat(password);
        checkPasswordStrength(password);
    }

    /**
     * 仅密码（A7 改密 / A15 管理端重置）：格式与强度不符<b>统一 U1102</b>
     * （qual R1：U1101 仅注册场景专用，05 契约 A7/A15 特有码列不含 U1101）。
     */
    public void checkPassword(String password) {
        if (isBadPasswordFormat(password) || !isStrongPassword(password)) {
            throw new BizException(ErrorCode.U1102);
        }
    }

    public void checkUsername(String username) {
        if (isBlankOrBadLength(username, USERNAME_MIN, USERNAME_MAX)
                || containsWhitespace(username)) {
            throw new BizException(ErrorCode.U1101);
        }
    }

    /** 注册场景专用（A1）：password 格式不符 U1101。 */
    public void checkPasswordFormat(String password) {
        if (isBadPasswordFormat(password)) {
            throw new BizException(ErrorCode.U1101);
        }
    }

    public void checkPasswordStrength(String password) {
        if (!isStrongPassword(password)) {
            throw new BizException(ErrorCode.U1102);
        }
    }

    /** password 格式：长度 6~50 且不含空白字符。 */
    private static boolean isBadPasswordFormat(String password) {
        return isBlankOrBadLength(password, PASSWORD_MIN, PASSWORD_MAX)
                || containsWhitespace(password);
    }

    /** password 强度：长度 ≥8 且同时包含字母与数字。 */
    private static boolean isStrongPassword(String password) {
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) {
                hasLetter = true;
            }
            if (Character.isDigit(c)) {
                hasDigit = true;
            }
        }
        return password.length() >= PASSWORD_STRENGTH_MIN && hasLetter && hasDigit;
    }

    private static boolean isBlankOrBadLength(String value, int min, int max) {
        return value == null || value.length() < min || value.length() > max;
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
