package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 账户列表行（M72 起，M73 扩为四来源）：账户字段 + 已付/已收/费用聚合 + 现算余额。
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
        BigDecimal balance) {
}
