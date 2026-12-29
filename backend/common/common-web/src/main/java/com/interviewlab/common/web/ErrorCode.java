package com.interviewlab.common.web;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 错误码注册表 —— docs/v2/03-技术约定与工程规范.md §3.4 全量 49 条（v2.0.0-frozen）。
 *
 * <p>编码规则（03 §3.2，冻结）：成功恒为数字 {@code 0}；失败为「服务前缀 + 4 位数字」字符串。
 * 千位 = 类别（x1xx 参数/校验、x2xx 认证/权限、x3xx 资源不存在、x4xx 状态冲突、
 * x51x 限流/配额、x52x 上游依赖、x53x 降级/不可用、x9xx 系统内部）；
 * 仅通用框架前导 G0xxx 为显式例外（G01xx → 400、G02xx → 401）。</p>
 *
 * <p>HTTP 状态码语义映射遵循 03 §3.3：<b>禁止 200 假成功</b>。
 * 新增码必须先在 03 §3.4 注册表登记（走 changelog），代码枚举与文档一致才允许合入。</p>
 */
public enum ErrorCode {

    // ===== G：网关/通用框架 =====
    G0101(400, "参数校验失败"),
    G0102(400, "请求体格式错误"),
    G0201(401, "未登录或登录已过期"),

    // ===== U：用户 =====
    U1101(400, "用户名或密码不符合要求"),
    U1102(400, "密码强度不足"),
    U2101(401, "用户名或密码错误"),
    U2102(403, "账号已被禁用"),
    U2103(403, "注册功能未开放"),
    U2104(403, "微信登录未开放"),
    U3101(404, "用户不存在"),
    U4101(409, "用户名已被占用"),
    U4102(409, "微信账号已绑定其他用户"),
    U5101(429, "操作过于频繁"),

    // ===== B：题库 =====
    B1101(400, "分类参数不合法"),
    B1102(400, "难度参数不合法"),
    B1103(400, "题目内容不符合 9 维规范或未达上架质检标准"),
    B2101(403, "请先登录后查看题目详情"),
    B2102(403, "无权执行管理操作"),
    B3101(404, "题目不存在或已下架"),
    B3102(404, "分类/知识点/标签不存在"),
    B3103(404, "学习路线/题单不存在"),
    B3104(404, "导入批次/质检问题不存在"),
    B4101(409, "题目业务键冲突（同岗位同分类同标准标题）"),
    B4102(409, "导入批次正在处理中"),
    B4103(409, "分类下仍有题目，禁止删除"),
    B4104(409, "上架中的题目禁止删除，请先下架"),
    B4105(409, "名称或标识已存在"),

    // ===== L：学习 =====
    L1101(400, "学习状态参数不合法"),
    L1102(400, "复习评分参数不合法"),
    L3101(404, "收藏/记录/笔记不存在"),
    L4101(409, "已收藏，请勿重复操作"),
    L4102(409, "该题已在错题本中"),

    // ===== E：考试 =====
    E1101(400, "组卷配置不合法"),
    E3101(404, "试卷/考试不存在"),
    E4101(409, "考试已交卷，禁止修改答案"),
    E4102(409, "已有进行中的考试"),
    E4103(409, "试卷已被使用，禁止删除"),

    // ===== A：AI =====
    A1101(400, "AI 请求内容为空或超长"),
    A2101(403, "AI 功能未开放"),
    A3101(404, "会话不存在"),
    A5101(429, "今日 AI 次数已用完"),
    A5102(429, "请求过于频繁"),

    // ===== G：网关运行时（与 §3.4 顺序一致，置于 A 段后） =====
    G5101(429, "请求过于频繁，请稍后重试"),
    A5201(502, "AI 服务暂时不可用，请稍后重试"),
    G5301(503, "服务繁忙，请稍后重试"),
    G9901(500, "系统开小差了"),

    // ===== O：运营/管理 =====
    O2101(403, "无权访问管理功能"),
    O3101(404, "审计/配置项不存在"),
    O4101(409, "配置键已存在");

    /** 注册码，如 "B1102"。 */
    private final String code;
    /** 语义化 HTTP 状态码（03 §3.3 映射，禁止 200 假成功）。 */
    private final int httpStatus;
    /** 用户可见默认消息（与 03 §3.4 注册表一致）。 */
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.code = name();
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public String getCode() {
        return code;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /**
     * 是否限流/配额类（x51x，03 §3.2 类别 5 子类 1：U5101/G5101/A5101/A5102）。
     * 该类错误响应统一追加 {@code Retry-After} 头（rev-arch R1 F-ARCH-02b）。
     */
    public boolean isRateLimitClass() {
        return code.length() >= 4 && code.charAt(1) == '5' && code.charAt(2) == '1';
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }

    // ---- 静态查询 ----

    private static final Map<String, ErrorCode> LOOKUP;

    static {
        Map<String, ErrorCode> m = new HashMap<>();
        for (ErrorCode e : values()) {
            ErrorCode prev = m.put(e.code, e);
            if (prev != null) {
                throw new IllegalStateException("错误码重复注册: " + e.code);
            }
        }
        LOOKUP = Collections.unmodifiableMap(m);
    }

    /** 按注册码查询枚举；未注册码返回 null（错误码注册制：未注册 = 不允许使用）。 */
    public static ErrorCode of(String code) {
        if (code == null) {
            return null;
        }
        return LOOKUP.get(code);
    }

    /** 注册表规模（恒为 49，机械核验用）。 */
    public static int registrySize() {
        return values().length;
    }
}
