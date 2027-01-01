package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 账户列表行（M72 起，M73 扩为四来源，M74 扩为六来源，M84 扩为七来源，M85 扩为八来源）：
 * 账户字段 + 已付（现金口径）/已收/费用/转入/转出/预付/预付退回聚合 + 现算余额。
 * 字段顺序必须与 {@code PaymentAccountMapper.ACCOUNT_COLUMNS} 的列一致。
 */
public record PaymentAccountRow(
        Long id,
        String code,
        String name,
        Integer type,
        String bankName,
        String accountNo,
        String channelCode,
        BigDecimal openingBalance,
        LocalDate openingDate,
        Integer status,
        Integer sortNo,
        String remark,
        BigDecimal paidAmount,
        Long paymentCount,
        BigDecimal receivedAmount,
        BigDecimal expenseAmount,
        BigDecimal transferInAmount,
        BigDecimal transferOutAmount,
        BigDecimal prepaidAmount,
        BigDecimal refundedAmount,
        BigDecimal balance) {

    /**
     * 兼容构造（M84 前的老签名，无预付、无退回）：两者都按 0.00 计。
     *
     * <p>只给单测构造行用；生产映射一律走主构造器（列顺序与 {@code ACCOUNT_COLUMNS} 对齐）。
     */
    public PaymentAccountRow(Long id, String code, String name, Integer type, String bankName,
                             String accountNo, String channelCode, BigDecimal openingBalance,
                             LocalDate openingDate, Integer status, Integer sortNo, String remark,
                             BigDecimal paidAmount, Long paymentCount, BigDecimal receivedAmount,
                             BigDecimal expenseAmount, BigDecimal transferInAmount,
                             BigDecimal transferOutAmount, BigDecimal balance) {
        this(id, code, name, type, bankName, accountNo, channelCode, openingBalance, openingDate,
                status, sortNo, remark, paidAmount, paymentCount, receivedAmount, expenseAmount,
                transferInAmount, transferOutAmount, BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2), balance);
    }

    /** 兼容构造（M84 期间的老签名，只有预付）：退回合计按 0.00 计。 */
    public PaymentAccountRow(Long id, String code, String name, Integer type, String bankName,
                             String accountNo, String channelCode, BigDecimal openingBalance,
                             LocalDate openingDate, Integer status, Integer sortNo, String remark,
                             BigDecimal paidAmount, Long paymentCount, BigDecimal receivedAmount,
                             BigDecimal expenseAmount, BigDecimal transferInAmount,
                             BigDecimal transferOutAmount, BigDecimal prepaidAmount,
                             BigDecimal balance) {
        this(id, code, name, type, bankName, accountNo, channelCode, openingBalance, openingDate,
                status, sortNo, remark, paidAmount, paymentCount, receivedAmount, expenseAmount,
                transferInAmount, transferOutAmount, prepaidAmount,
                BigDecimal.ZERO.setScale(2), balance);
    }
}
