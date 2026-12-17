package com.yichen.mall.common.api;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 统一响应结构：成功/失败工厂与错误码透传。
 */
class RTest {

    @Test
    void okWithoutData() {
        R<Void> r = R.ok();
        assertEquals(0, r.getCode());
        assertEquals("成功", r.getMsg());
        assertNull(r.getData());
    }

    @Test
    void okCarriesData() {
        R<Map<String, String>> r = R.ok(Map.of("k", "v"));
        assertEquals(0, r.getCode());
        assertEquals("v", r.getData().get("k"));
    }

    @Test
    void failUsesResultCode() {
        R<Void> r = R.fail(ResultCode.FORBIDDEN);
        assertEquals(ResultCode.FORBIDDEN.getCode(), r.getCode());
        assertEquals(ResultCode.FORBIDDEN.getMsg(), r.getMsg());
        assertNull(r.getData());
    }

    @Test
    void failKeepsCustomCodeAndMessage() {
        R<Void> r = R.fail(1000, "库存不足");
        assertEquals(1000, r.getCode());
        assertEquals("库存不足", r.getMsg());
    }
}
