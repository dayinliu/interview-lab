package com.interviewlab.common.web;

import java.util.List;

/**
 * 分页响应固定结构（03 §3.1，与 1.0 PageVO 兼容）：
 * {@code data = { "list": [...], "total": 1234, "page": 1, "size": 20 }}。
 */
public class PageVO<T> {

    private List<T> list;
    private long total;
    private int page;
    private int size;

    public PageVO() {
    }

    public PageVO(List<T> list, long total, int page, int size) {
        this.list = list != null ? list : List.of();
        this.total = total;
        this.page = page;
        this.size = size;
    }

    /** 组装分页（防御性：list 为 null 默认空列表；req 或其字段缺失按 1/20 兜底，防空拆箱 NPE）。 */
    public static <T> PageVO<T> of(List<T> list, long total, PageReq req) {
        int page = (req != null && req.getPage() != null && req.getPage() > 0) ? req.getPage() : 1;
        int size = (req != null && req.getSize() != null && req.getSize() > 0) ? req.getSize() : 20;
        return new PageVO<>(list, total, page, size);
    }

    /** 空页。 */
    public static <T> PageVO<T> empty(PageReq req) {
        return new PageVO<>(List.of(), 0, req.getPage(), req.getSize());
    }

    public List<T> getList() {
        return list;
    }

    public void setList(List<T> list) {
        this.list = list;
    }

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = total;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int getSize() {
        return size;
    }

    public void setSize(int size) {
        this.size = size;
    }
}
