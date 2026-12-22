package com.yichen.mall.common.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 统一分页结构：构造、空页与赋值。
 */
class PageResultTest {

    @Test
    void ofKeepsTotalAndRecordsAsGiven() {
        List<String> records = List.of("a", "b", "c");

        PageResult<String> page = PageResult.of(42L, records);

        assertEquals(42L, page.getTotal());
        assertSame(records, page.getRecords(), "记录列表应原样持有，不做拷贝");
    }

    @Test
    void emptyReturnsZeroTotalAndEmptyList() {
        PageResult<String> page = PageResult.empty();

        assertEquals(0L, page.getTotal());
        assertNotNull(page.getRecords());
        assertTrue(page.getRecords().isEmpty());
    }

    @Test
    void settersReplaceValues() {
        PageResult<String> page = PageResult.empty();

        page.setTotal(7L);
        page.setRecords(List.of("x"));

        assertEquals(7L, page.getTotal());
        assertEquals(List.of("x"), page.getRecords());
    }
}
