package com.interviewlab.common.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 分页请求（03 §3.1，冻结）：{@code page} 从 1 起，{@code size} 默认 20、最大 100。
 */
public class PageReq {

    @NotNull
    @Min(1)
    private Integer page = 1;

    @NotNull
    @Min(1)
    @Max(100)
    private Integer size = 20;

    public PageReq() {
    }

    public PageReq(Integer page, Integer size) {
        this.page = page != null ? page : 1;
        this.size = size != null ? size : 20;
    }

    public Integer getPage() {
        return page;
    }

    public void setPage(Integer page) {
        this.page = page;
    }

    public Integer getSize() {
        return size;
    }

    public void setSize(Integer size) {
        this.size = size;
    }

    /** MyBatis-Plus 偏移量（下界保护：page/size 为 null 或 &lt;=0 时按默认值 1/20 计算，rev-qual R1）。 */
    public long offset() {
        int p = (page != null && page > 0) ? page : 1;
        int s = (size != null && size > 0) ? size : 20;
        return (long) (p - 1) * s;
    }
}
