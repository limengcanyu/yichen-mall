package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 转账列表行（M74）。字段顺序必须与 {@code CashTransferMapper.selectRows} 的列一致。
 *
 * <p>账户名是<b>快照</b>：转出 / 转入账户改名不回刷历史转账（同 M57 供应商名、M73 费用账户名）。
 */
public record CashTransferRow(
        Long id,
        String transferNo,
        Long fromAccountId,
        String fromAccountName,
        Long toAccountId,
        String toAccountName,
        BigDecimal amount,
        LocalDate transferDate,
        String handler,
        Integer status,
        String voidReason,
        LocalDateTime voidedAt,
        String remark) {
}
