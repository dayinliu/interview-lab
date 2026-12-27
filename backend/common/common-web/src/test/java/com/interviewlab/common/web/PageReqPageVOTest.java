package com.interviewlab.common.web;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 分页工具：page 从 1 起、size 默认 20/最大 100 校验（03 §3.1）。 */
class PageReqPageVOTest {

    private final Validator validator;

    PageReqPageVOTest() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @Test
    void should_default_to_page_1_and_size_20() {
        PageReq req = new PageReq();
        assertThat(req.getPage()).isEqualTo(1);
        assertThat(req.getSize()).isEqualTo(20);
        assertThat(validator.validate(req)).isEmpty();
    }

    @Test
    void should_reject_page_below_1() {
        PageReq req = new PageReq(0, 20);
        assertThat(validator.validate(req)).extracting(v -> v.getPropertyPath().toString()).contains("page");
    }

    @Test
    void should_reject_size_above_100() {
        PageReq req = new PageReq(1, 101);
        assertThat(validator.validate(req)).extracting(v -> v.getPropertyPath().toString()).contains("size");
    }

    @Test
    void should_accept_valid_boundary_1_and_100() {
        PageReq req = new PageReq(1, 100);
        assertThat(validator.validate(req)).isEmpty();
        assertThat(req.offset()).isZero();
    }

    @Test
    void page_vo_should_match_contract_shape() {
        PageVO<String> vo = PageVO.of(List.of("a", "b"), 2, new PageReq(1, 20));
        assertThat(vo.getList()).containsExactly("a", "b");
        assertThat(vo.getTotal()).isEqualTo(2);
        assertThat(vo.getPage()).isEqualTo(1);
        assertThat(vo.getSize()).isEqualTo(20);

        PageVO<String> empty = PageVO.empty(new PageReq(3, 20));
        assertThat(empty.getList()).isEmpty();
        assertThat(empty.getTotal()).isZero();
    }

    @Test
    void page_req_and_page_vo_should_support_setters() {
        PageReq req = new PageReq();
        req.setPage(2);
        req.setSize(50);
        assertThat(req.getPage()).isEqualTo(2);
        assertThat(req.getSize()).isEqualTo(50);
        assertThat(req.offset()).isEqualTo(50);

        PageVO<String> vo = new PageVO<>();
        vo.setList(List.of("x"));
        vo.setTotal(1);
        vo.setPage(2);
        vo.setSize(50);
        assertThat(vo.getList()).containsExactly("x");
        assertThat(vo.getTotal()).isEqualTo(1);
        assertThat(vo.getPage()).isEqualTo(2);
        assertThat(vo.getSize()).isEqualTo(50);
    }
}
