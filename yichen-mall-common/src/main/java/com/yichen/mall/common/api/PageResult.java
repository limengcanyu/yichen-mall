package com.yichen.mall.common.api;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 统一分页响应结构。
 *
 * @param <T> 记录类型
 */
public class PageResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long total;
    private List<T> records;

    public static <T> PageResult<T> of(long total, List<T> records) {
        PageResult<T> p = new PageResult<>();
        p.total = total;
        p.records = records;
        return p;
    }

    public static <T> PageResult<T> empty() {
        return of(0L, Collections.emptyList());
    }

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }

    public List<T> getRecords() {
        return records;
    }

    public void setRecords(List<T> records) {
        this.records = records;
    }
}
