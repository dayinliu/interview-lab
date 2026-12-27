package com.interviewlab.common.web;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 必测（06 §2）：错误码枚举 → HTTP 映射对表 03 §3.4 全量 49 条逐行机械断言（防漏码/错码），
 * 并按 03 §3.3 类别映射规则做全枚举一致性校验。
 */
class ErrorCodeTest {

    /** 03 §3.4 注册表全量 49 条：{code, httpStatus, defaultMessage}。 */
    private static final String[][] REGISTRY = {
            {"G0101", "400", "参数校验失败"},
            {"G0102", "400", "请求体格式错误"},
            {"G0201", "401", "未登录或登录已过期"},
            {"U1101", "400", "用户名或密码不符合要求"},
            {"U1102", "400", "密码强度不足"},
            {"U2101", "401", "用户名或密码错误"},
            {"U2102", "403", "账号已被禁用"},
            {"U2103", "403", "注册功能未开放"},
            {"U2104", "403", "微信登录未开放"},
            {"U3101", "404", "用户不存在"},
            {"U4101", "409", "用户名已被占用"},
            {"U4102", "409", "微信账号已绑定其他用户"},
            {"U5101", "429", "操作过于频繁"},
            {"B1101", "400", "分类参数不合法"},
            {"B1102", "400", "难度参数不合法"},
            {"B1103", "400", "题目内容不符合 9 维规范或未达上架质检标准"},
            {"B2101", "403", "请先登录后查看题目详情"},
            {"B2102", "403", "无权执行管理操作"},
            {"B3101", "404", "题目不存在或已下架"},
            {"B3102", "404", "分类/知识点/标签不存在"},
            {"B3103", "404", "学习路线/题单不存在"},
            {"B3104", "404", "导入批次/质检问题不存在"},
            {"B4101", "409", "题目业务键冲突（同岗位同分类同标准标题）"},
            {"B4102", "409", "导入批次正在处理中"},
            {"B4103", "409", "分类下仍有题目，禁止删除"},
            {"B4104", "409", "上架中的题目禁止删除，请先下架"},
            {"B4105", "409", "名称或标识已存在"},
            {"L1101", "400", "学习状态参数不合法"},
            {"L1102", "400", "复习评分参数不合法"},
            {"L3101", "404", "收藏/记录/笔记不存在"},
            {"L4101", "409", "已收藏，请勿重复操作"},
            {"L4102", "409", "该题已在错题本中"},
            {"E1101", "400", "组卷配置不合法"},
            {"E3101", "404", "试卷/考试不存在"},
            {"E4101", "409", "考试已交卷，禁止修改答案"},
            {"E4102", "409", "已有进行中的考试"},
            {"E4103", "409", "试卷已被使用，禁止删除"},
            {"A1101", "400", "AI 请求内容为空或超长"},
            {"A2101", "403", "AI 功能未开放"},
            {"A3101", "404", "会话不存在"},
            {"A5101", "429", "今日 AI 次数已用完"},
            {"A5102", "429", "请求过于频繁"},
            {"G5101", "429", "请求过于频繁，请稍后重试"},
            {"A5201", "502", "AI 服务暂时不可用，请稍后重试"},
            {"G5301", "503", "服务繁忙，请稍后重试"},
            {"G9901", "500", "系统开小差了"},
            {"O2101", "403", "无权访问管理功能"},
            {"O3101", "404", "审计/配置项不存在"},
            {"O4101", "409", "配置键已存在"},
    };

    @Test
    void should_contain_exactly_49_registered_codes() {
        assertThat(ErrorCode.registrySize()).isEqualTo(49);
        assertThat(ErrorCode.values().length).isEqualTo(49);
        assertThat(REGISTRY.length).isEqualTo(49);
    }

    @Test
    void should_match_registry_code_http_and_message_row_by_row() {
        for (String[] row : REGISTRY) {
            ErrorCode e = ErrorCode.of(row[0]);
            assertThat(e).as("注册码 %s 缺失", row[0]).isNotNull();
            assertThat(e.getHttpStatus()).as("%s HTTP 状态", row[0]).isEqualTo(Integer.parseInt(row[1]));
            assertThat(e.getDefaultMessage()).as("%s 默认消息", row[0]).isEqualTo(row[2]);
            assertThat(e.getCode()).isEqualTo(row[0]);
        }
    }

    /** 03 §3.3 类别 → HTTP 语义映射全枚举一致性校验。 */
    @Test
    void should_follow_category_to_http_mapping_rules_for_all_codes() {
        for (ErrorCode e : ErrorCode.values()) {
            String code = e.getCode();
            int http = e.getHttpStatus();
            String prefix = code.substring(0, 1);
            int category = Integer.parseInt(code.substring(1, 2));
            if ("G".equals(prefix)) {
                // G0xxx 例外：G01xx→400、G02xx→401；网关运行时 G51x→429、G53x→503、G99x→500
                if (code.startsWith("G01")) {
                    assertThat(http).as(code).isEqualTo(400);
                } else if (code.startsWith("G02")) {
                    assertThat(http).as(code).isEqualTo(401);
                } else if (code.startsWith("G51")) {
                    assertThat(http).as(code).isEqualTo(429);
                } else if (code.startsWith("G53")) {
                    assertThat(http).as(code).isEqualTo(503);
                } else if (code.startsWith("G99")) {
                    assertThat(http).as(code).isEqualTo(500);
                } else {
                    throw new AssertionError("未识别的 G 段类别: " + code);
                }
            } else {
                switch (category) {
                    case 1 -> assertThat(http).as(code).isEqualTo(400);
                    case 2 -> assertThat(http).as(code).isIn(List.of(401, 403));
                    case 3 -> assertThat(http).as(code).isEqualTo(404);
                    case 4 -> assertThat(http).as(code).isEqualTo(409);
                    case 5 -> {
                        int sub = Integer.parseInt(code.substring(2, 3));
                        int expected = sub == 1 ? 429 : sub == 2 ? 502 : 503;
                        assertThat(http).as(code).isEqualTo(expected);
                    }
                    case 9 -> assertThat(http).as(code).isEqualTo(500);
                    default -> throw new AssertionError("未识别类别: " + code);
                }
            }
        }
    }

    @Test
    void should_return_null_for_unknown_or_blank_code() {
        assertThat(ErrorCode.of(null)).isNull();
        assertThat(ErrorCode.of("X9999")).isNull();
        assertThat(ErrorCode.of("g0101")).isNull(); // 大小写敏感，注册码精确匹配
    }

    @Test
    void biz_exception_should_carry_registered_code_and_semantic_http() {
        BizException e = new BizException(ErrorCode.B2101);
        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.B2101);
        assertThat(e.getErrorCode().getHttpStatus()).isEqualTo(403);
        assertThat(e.getMessage()).isEqualTo("请先登录后查看题目详情");

        BizException custom = new BizException(ErrorCode.B1102, "难度参数不合法（1简单/2中等/3困难）");
        assertThat(custom.getMessage()).isEqualTo("难度参数不合法（1简单/2中等/3困难）");
    }
}
