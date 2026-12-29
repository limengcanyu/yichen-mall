package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 费用列表行（M73）。字段顺序必须与 {@code ExpenseMapper.selectRows} 的列一致。 */
public record ExpenseRow(
        Long id,
        String expenseNo,
        Integer category,
        BigDecimal amount,
        Long accountId,
        String accountName,
        LocalDate expenseDate,
        String handler,
        Integer status,
        String voidReason,
        LocalDateTime voidedAt,
        String remark) {
}
