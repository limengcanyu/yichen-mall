package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 账户列表行（M72）：账户字段 + 已付聚合 + 现算余额。字段顺序必须与 {@code selectRows} 的列一致。 */
public record PaymentAccountRow(
        Long id,
        String code,
        String name,
        Integer type,
        String bankName,
        String accountNo,
        BigDecimal openingBalance,
        LocalDate openingDate,
        Integer status,
        Integer sortNo,
        String remark,
        BigDecimal paidAmount,
        Long paymentCount,
        BigDecimal balance) {
}
