package com.yichen.mall.framework.idempotency;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 幂等键纯函数（M90）：头格式、路径归一化、两个哈希的稳定性。
 */
class IdempotencyKeysTest {

    @Test
    void acceptsUuidLikeKeysAndPlainKeys() {
        assertTrue(IdempotencyKeys.validKey("7d3f9a2c-4b1e-4f6a-9c2d-1a2b3c4d5e6f"));
        assertTrue(IdempotencyKeys.validKey("0123456789abcdef"));
        assertTrue(IdempotencyKeys.validKey("A_b-0123456789abcdef"));
        assertTrue(IdempotencyKeys.validKey("x".repeat(64)));
    }

    @Test
    void rejectsTooShortTooLongAndIllegalChars() {
        assertFalse(IdempotencyKeys.validKey("short"), "15 位以下不接受");
        assertFalse(IdempotencyKeys.validKey("x".repeat(65)), "64 位以上不接受");
        assertFalse(IdempotencyKeys.validKey("0123456789abcdef!"), "感叹号不在允许字符集");
        assertFalse(IdempotencyKeys.validKey("0123456789abcde "), "空格不接受");
        assertFalse(IdempotencyKeys.validKey("优惠券0123456789abcdef"), "中文不接受");
        assertFalse(IdempotencyKeys.validKey(null));
    }

    @Test
    void blankTreatsNullAndWhitespaceAsAbsent() {
        assertTrue(IdempotencyKeys.blank(null));
        assertTrue(IdempotencyKeys.blank("   "));
        assertFalse(IdempotencyKeys.blank("0123456789abcdef"));
    }

    @Test
    void normalizePathReplacesNumericSegments() {
        assertEquals("/api/coupons/*/claim", IdempotencyKeys.normalizePath("/api/coupons/12/claim"));
        assertEquals("/api/orders/*/refunds", IdempotencyKeys.normalizePath("/api/orders/987/refunds"));
        assertEquals("/api/orders", IdempotencyKeys.normalizePath("/api/orders"));
    }

    @Test
    void normalizePathDropsQueryString() {
        assertEquals("/api/orders", IdempotencyKeys.normalizePath("/api/orders?from=h5"));
    }

    @Test
    void normalizePathKeepsAlphaNumericCodesUntouched() {
        assertEquals("/api/orders/*/refunds", IdempotencyKeys.normalizePath("/api/orders/12/refunds"));
        assertEquals("/api/shops/plat/orders", IdempotencyKeys.normalizePath("/api/shops/plat/orders"));
    }

    @Test
    void normalizePathHandlesNullAndEmpty() {
        assertEquals("/", IdempotencyKeys.normalizePath(null));
        assertEquals("/", IdempotencyKeys.normalizePath(""));
    }

    @Test
    void keyHashIsStableAndScoped() {
        String base = IdempotencyKeys.keyHash(0, 7, "/api/orders", "0123456789abcdef");
        assertEquals(base, IdempotencyKeys.keyHash(0, 7, "/api/orders", "0123456789abcdef"));
        assertNotEquals(base, IdempotencyKeys.keyHash(1, 7, "/api/orders", "0123456789abcdef"), "跨店必须不同");
        assertNotEquals(base, IdempotencyKeys.keyHash(0, 8, "/api/orders", "0123456789abcdef"), "跨用户必须不同");
        assertNotEquals(base, IdempotencyKeys.keyHash(0, 7, "/api/payments", "0123456789abcdef"),
                "跨接口必须不同");
        assertEquals(64, base.length());
    }

    @Test
    void requestHashDetectsBodyAndPathChanges() {
        String base = IdempotencyKeys.requestHash("post", "/api/orders", "{\"a\":1}");
        assertEquals(base, IdempotencyKeys.requestHash("POST", "/api/orders", "{\"a\":1}"), "方法大小写不敏感");
        assertNotEquals(base, IdempotencyKeys.requestHash("POST", "/api/orders", "{\"a\":2}"), "体变必须不同");
        assertNotEquals(base, IdempotencyKeys.requestHash("POST", "/api/orders/1/refunds", "{\"a\":1}"));
        assertEquals(64, base.length());
    }

    @Test
    void hashSeparatorPreventsConcatenationCollisions() {
        // "ab" + "" 与 "a" + "b" 拼接后不能同值
        assertNotEquals(IdempotencyKeys.requestHash("POST", "ab", ""), IdempotencyKeys.requestHash("POST", "a", "b"));
    }

    @Test
    void appliesToOnlyForPostAndWhitelistedPaths() {
        IdempotencyProperties props = new IdempotencyProperties();
        assertTrue(IdempotencyKeys.appliesTo(props, "POST", "/api/orders"));
        assertTrue(IdempotencyKeys.appliesTo(props, "post", "/api/orders/12/refunds"));
        assertTrue(IdempotencyKeys.appliesTo(props, "POST", "/api/payments"));
        assertTrue(IdempotencyKeys.appliesTo(props, "POST", "/api/coupons/9/claim"));
        assertFalse(IdempotencyKeys.appliesTo(props, "GET", "/api/orders"), "查询不走幂等");
        assertFalse(IdempotencyKeys.appliesTo(props, "POST", "/api/orders/12"), "未列出的路径不走幂等");
        assertFalse(IdempotencyKeys.appliesTo(props, "POST", "/api/mall/guest"));
    }

    @Test
    void appliesToFalseWhenDisabledOrEmpty() {
        IdempotencyProperties disabled = new IdempotencyProperties();
        disabled.setEnabled(false);
        assertFalse(IdempotencyKeys.appliesTo(disabled, "POST", "/api/orders"));

        IdempotencyProperties empty = new IdempotencyProperties();
        empty.setPaths(List.of());
        assertFalse(IdempotencyKeys.appliesTo(empty, "POST", "/api/orders"));

        assertFalse(IdempotencyKeys.appliesTo(null, "POST", "/api/orders"));
        assertFalse(IdempotencyKeys.appliesTo(new IdempotencyProperties(), null, "/api/orders"));
    }
}
