package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 结账快照明细行（M75）：批次 × 账户。
 *
 * <p>{@code accountCode} 来自 {@code LEFT JOIN pms_payment_account}——账户被删后为 null，
 * 历史单仍要能打开（同 M74 转账详情对已删账户的处理）。{@code liveClosing} 不在这里：
 * 那是「实时重算」的结论，由服务层算，不进 SQL。
 */
public record AccountCloseItemRow(
        Long id,
        Long accountId,
        String accountCode,
        String accountName,
        BigDecimal openingBalance,
        BigDecimal inflow,
        BigDecimal outflow,
        BigDecimal closingBalance,
        BigDecimal paidAmount,
        BigDecimal receivedAmount,
        BigDecimal expenseAmount,
        BigDecimal transferIn,
        BigDecimal transferOut,
        BigDecimal prepaidAmount,
        BigDecimal prepaidRefundAmount,
        Integer dayCount) {

    /** 兼容构造（M84 期间的老签名，只有预付）：预付退回按 0.00 计，只给单测用。 */
    public AccountCloseItemRow(Long id, Long accountId, String accountCode, String accountName,
                               BigDecimal openingBalance, BigDecimal inflow, BigDecimal outflow,
                               BigDecimal closingBalance, BigDecimal paidAmount, BigDecimal receivedAmount,
                               BigDecimal expenseAmount, BigDecimal transferIn, BigDecimal transferOut,
                               BigDecimal prepaidAmount, Integer dayCount) {
        this(id, accountId, accountCode, accountName, openingBalance, inflow, outflow, closingBalance,
                paidAmount, receivedAmount, expenseAmount, transferIn, transferOut, prepaidAmount,
                BigDecimal.ZERO.setScale(2), dayCount);
    }

    /** 兼容构造（M84 前的老签名）：预付与退回都按 0.00 计，只给单测用。 */
    public AccountCloseItemRow(Long id, Long accountId, String accountCode, String accountName,
                               BigDecimal openingBalance, BigDecimal inflow, BigDecimal outflow,
                               BigDecimal closingBalance, BigDecimal paidAmount, BigDecimal receivedAmount,
                               BigDecimal expenseAmount, BigDecimal transferIn, BigDecimal transferOut,
                               Integer dayCount) {
        this(id, accountId, accountCode, accountName, openingBalance, inflow, outflow, closingBalance,
                paidAmount, receivedAmount, expenseAmount, transferIn, transferOut,
                BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), dayCount);
    }
}
