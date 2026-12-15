package com.yichen.mall.common.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 分页参数归一化：默认值、下限与上限。
 */
class PageQueryTest {

    @Test
    void pageNoBelowOneFallsBackToFirstPage() {
        assertEquals(1L, PageQuery.pageNo(0));
        assertEquals(1L, PageQuery.pageNo(-8));
        assertEquals(5L, PageQuery.pageNo(5));
    }

    @Test
    void nonPositivePageSizeUsesDefault() {
        assertEquals(20L, PageQuery.pageSize(0, 20));
        assertEquals(10L, PageQuery.pageSize(-3, 10));
    }

    @Test
    void oversizedPageSizeIsCapped() {
        assertEquals(PageQuery.MAX_PAGE_SIZE, PageQuery.pageSize(100_000, 10));
        assertEquals(100L, PageQuery.pageSize(101, 20));
    }

    @Test
    void pageSizeWithinRangeIsKept() {
        assertEquals(30L, PageQuery.pageSize(30, 10));
        assertEquals(1L, PageQuery.pageSize(1, 10));
    }
}
