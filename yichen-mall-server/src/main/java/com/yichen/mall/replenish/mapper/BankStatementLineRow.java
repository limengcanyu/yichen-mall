package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 银行对账单逐行（M76）：只装表里的列，勾对对象的单号与名称由服务层用
 * {@link AccountFlowRow} 的流水集补齐（不在详情查询里做一次四表 LEFT JOIN）。
 */
public record BankStatementLineRow(
        Long id,
        Long statementId,
        LocalDate txnDate,
        Integer direction,
        BigDecimal amount,
        BigDecimal balanceAfter,
        String counterparty,
        String summary,
        String bankTxnNo,
        Integer matchSource,
        Long matchRefId,
        Integer matchType,
        LocalDateTime matchedAt,
        String matchedBy) {
}
