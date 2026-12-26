package com.yichen.mall.replenish.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 采购金额算式单测（M61）：缺价传播（null 而不是 0）、2 位 HALF_UP、合计「全有价才算」。
 */
class PurchaseAmountsTest {

    @Test
    void amountOfMultipliesAndKeepsTwoScale() {
        assertEquals(new BigDecimal("2124.00"),
                PurchaseAmounts.amountOf(24, new BigDecimal("88.50")));
        assertEquals(new BigDecimal("0.00"),
                PurchaseAmounts.amountOf(0, new BigDecimal("88.50")));
    }

    @Test
    void amountOfPropagatesNullWhenPriceMissing() {
        assertNull(PurchaseAmounts.amountOf(10, null));
        assertNull(PurchaseAmounts.amountOf(null, new BigDecimal("1.00")));
        assertNull(PurchaseAmounts.amountOf(null, null));
    }

    @Test
    void amountOfRoundsHalfUp() {
        // 3 × 0.005 = 0.015 → 0.02（HALF_UP，不是银行家舍入）
        assertEquals(new BigDecimal("0.02"),
                PurchaseAmounts.amountOf(3, new BigDecimal("0.005")));
    }

    @Test
    void totalOfSumsAllAmounts() {
        assertEquals(new BigDecimal("300.00"), PurchaseAmounts.totalOf(List.of(
                new BigDecimal("100.00"), new BigDecimal("200.00"))));
    }

    @Test
    void totalOfReturnsNullWhenAnyAmountMissing() {
        // 任一行缺价即整单「算不全」：不给部分和，避免财务把残值和当真金额
        assertNull(PurchaseAmounts.totalOf(Arrays.asList(new BigDecimal("100.00"), null)));
        assertNull(PurchaseAmounts.totalOf(
                Arrays.asList(new BigDecimal("100.00"), null, new BigDecimal("5.00"))));
    }

    @Test
    void totalOfEmptyCollectionIsZeroNotMissing() {
        assertEquals(new BigDecimal("0.00"), PurchaseAmounts.totalOf(List.of()));
        assertEquals(new BigDecimal("0.00"), PurchaseAmounts.totalOf(null));
    }

    @Test
    void totalOfKeepsTwoScale() {
        assertEquals(new BigDecimal("0.30"),
                PurchaseAmounts.totalOf(List.of(new BigDecimal("0.10"), new BigDecimal("0.20"))));
    }
}
