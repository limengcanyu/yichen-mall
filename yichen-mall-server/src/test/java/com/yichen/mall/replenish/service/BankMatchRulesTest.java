package com.yichen.mall.replenish.service;

import com.yichen.mall.replenish.mapper.AccountFlowRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 银行对账匹配判定（M76）：日期窗口两端、金额一分不差、方向必须一致、唯一候选才勾、
 * 有效流水判据（回款恒有效 / 付款费用转账看 status=0）。
 */
class BankMatchRulesTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 5);

    @Test
    void windowIsInclusiveOnBothEnds() {
        assertTrue(BankMatchRules.inWindow(DAY, DAY.minusDays(3)));
        assertTrue(BankMatchRules.inWindow(DAY, DAY.plusDays(3)));
        assertFalse(BankMatchRules.inWindow(DAY, DAY.plusDays(4)));
        assertFalse(BankMatchRules.inWindow(DAY, DAY.minusDays(4)));
    }

    @Test
    void windowRejectsNulls() {
        assertFalse(BankMatchRules.inWindow(null, DAY));
        assertFalse(BankMatchRules.inWindow(DAY, null));
    }

    @Test
    void amountMustMatchToTheCent() {
        assertTrue(BankMatchRules.sameAmount(new BigDecimal("300.00"), new BigDecimal("300")));
        assertFalse(BankMatchRules.sameAmount(new BigDecimal("300.00"), new BigDecimal("300.01")));
        assertFalse(BankMatchRules.sameAmount(null, new BigDecimal("300.00")));
    }

    @Test
    void directionMustBeEqual() {
        assertTrue(BankMatchRules.sameDirection(2, 2));
        assertFalse(BankMatchRules.sameDirection(2, 1));
        assertFalse(BankMatchRules.sameDirection(null, 1));
    }

    @Test
    void effectiveFlowKeepsEveryReceiptButChecksStatusOfOthers() {
        assertTrue(BankMatchRules.isEffectiveFlow(AccountFlowRow.SOURCE_RECEIPT, 0));
        assertTrue(BankMatchRules.isEffectiveFlow(AccountFlowRow.SOURCE_RECEIPT, 1));
        assertTrue(BankMatchRules.isEffectiveFlow(AccountFlowRow.SOURCE_PAYMENT, 0));
        assertFalse(BankMatchRules.isEffectiveFlow(AccountFlowRow.SOURCE_PAYMENT, 1));
        assertFalse(BankMatchRules.isEffectiveFlow(AccountFlowRow.SOURCE_EXPENSE, null));
        assertFalse(BankMatchRules.isEffectiveFlow(null, 0));
    }

    @Test
    void matchableNeedsDirectionAmountAndWindow() {
        AccountFlowRow flow = flow(AccountFlowRow.SOURCE_PAYMENT, 2, "300.00", DAY.minusDays(1), 0);
        assertTrue(BankMatchRules.matchable(DAY, 2, new BigDecimal("300.00"), flow));
        assertFalse(BankMatchRules.matchable(DAY, 1, new BigDecimal("300.00"), flow));
        assertFalse(BankMatchRules.matchable(DAY, 2, new BigDecimal("301.00"), flow));
        assertFalse(BankMatchRules.matchable(DAY.plusDays(10), 2, new BigDecimal("300.00"), flow));
    }

    @Test
    void matchableRejectsVoidedPayment() {
        AccountFlowRow flow = flow(AccountFlowRow.SOURCE_PAYMENT, 2, "300.00", DAY, 1);
        assertFalse(BankMatchRules.matchable(DAY, 2, new BigDecimal("300.00"), flow));
    }

    @Test
    void uniqueCandidateOnlyTrustsSingleHit() {
        AccountFlowRow one = flow(AccountFlowRow.SOURCE_PAYMENT, 2, "300.00", DAY, 0);
        assertEquals(one, BankMatchRules.uniqueCandidate(List.of(one)));
        assertNull(BankMatchRules.uniqueCandidate(List.of()));
        assertNull(BankMatchRules.uniqueCandidate(List.of(one, one)));
        assertNull(BankMatchRules.uniqueCandidate(null));
    }

    @Test
    void dateOfTakesLocalDatePart() {
        AccountFlowRow flow = flow(AccountFlowRow.SOURCE_EXPENSE, 2, "1.00",
                LocalDateTime.of(2026, 12, 5, 23, 59), 0);
        assertEquals(DAY, BankMatchRules.dateOf(flow));
        assertNull(BankMatchRules.dateOf(null));
    }

    private static AccountFlowRow flow(int source, int direction, String amount, LocalDate day, Integer status) {
        return flow(source, direction, amount, day.atStartOfDay(), status);
    }

    private static AccountFlowRow flow(int source, int direction, String amount, LocalDateTime at, Integer status) {
        return new AccountFlowRow(source, 9L, "REF-9", at, direction, new BigDecimal(amount),
                null, "对方", null, null, status, null, null, "账户", "备注", 0L);
    }
}
