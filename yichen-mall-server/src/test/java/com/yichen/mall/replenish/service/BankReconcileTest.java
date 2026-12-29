package com.yichen.mall.replenish.service;

import com.yichen.mall.replenish.dto.BankStatementViews;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 余额调节表（M76）：两个净额都从本侧期末里减掉、缺银行期末不出差额、差额为 0 才算平。
 */
class BankReconcileTest {

    @Test
    void subtractsBankOnlyNetFromStatementSide() {
        BankStatementViews.Reconcile r = BankReconcile.of(new BigDecimal("44500.00"),
                new BigDecimal("44320.00"), new BigDecimal("180.00"), BigDecimal.ZERO);
        assertEquals(new BigDecimal("44320.00"), r.adjustedBank());
        assertEquals(new BigDecimal("44320.00"), r.adjustedBook());
        assertEquals(0, r.variance().signum());
        assertTrue(r.balanced());
    }

    @Test
    void subtractsBookOnlyOutflowToAddItBackToBookSide() {
        // 账内记了 300 付款、银行还没扣：bookOnlyNet = −300 → 调整后账面 = 账面 + 300
        BankStatementViews.Reconcile r = BankReconcile.of(new BigDecimal("44620.00"),
                new BigDecimal("44320.00"), BigDecimal.ZERO, new BigDecimal("-300.00"));
        assertEquals(new BigDecimal("44620.00"), r.adjustedBank());
        assertEquals(new BigDecimal("44620.00"), r.adjustedBook());
        assertEquals(0, r.variance().signum());
        assertTrue(r.balanced());
    }

    @Test
    void subtractsBookOnlyInflowToTakeItAway() {
        // 账内记了 500 回款、银行还没到：bookOnlyNet = +500 → 调整后账面 = 账面 − 500
        BankStatementViews.Reconcile r = BankReconcile.of(new BigDecimal("44320.00"),
                new BigDecimal("44820.00"), BigDecimal.ZERO, new BigDecimal("500.00"));
        assertEquals(new BigDecimal("44320.00"), r.adjustedBook());
        assertEquals(0, r.variance().signum());
        assertTrue(r.balanced());
    }

    @Test
    void missingStatementBalanceYieldsNoVariance() {
        BankStatementViews.Reconcile r = BankReconcile.of(null, new BigDecimal("44320.00"),
                new BigDecimal("100.00"), new BigDecimal("-300.00"));
        assertNull(r.adjustedBank());
        assertNull(r.variance());
        assertFalse(r.balanced());
        assertEquals(new BigDecimal("44620.00"), r.adjustedBook());
    }

    @Test
    void nullNetsAreTreatedAsZero() {
        BankStatementViews.Reconcile r = BankReconcile.of(new BigDecimal("100.00"),
                new BigDecimal("100.00"), null, null);
        assertEquals(BigDecimal.ZERO, r.bankOnlyNet());
        assertEquals(BigDecimal.ZERO, r.bookOnlyNet());
        assertEquals(0, r.variance().signum());
        assertTrue(r.balanced());
    }

    @Test
    void negativeVarianceKeepsSign() {
        BankStatementViews.Reconcile r = BankReconcile.of(new BigDecimal("44220.00"),
                new BigDecimal("44320.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        assertEquals(new BigDecimal("-100.00"), r.variance());
        assertFalse(r.balanced());
    }

    @Test
    void nullBookBalanceIsTreatedAsZero() {
        BankStatementViews.Reconcile r = BankReconcile.of(new BigDecimal("0.00"), null, null, null);
        assertEquals(BigDecimal.ZERO, r.bookBalance());
        assertEquals(0, r.variance().signum());
        assertTrue(r.balanced());
    }
}
