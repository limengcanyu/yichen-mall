package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 银行对账单批次列表行（M76）。
 *
 * <p>{@code matchedCount} <b>不落列</b>：已勾行数随勾对变化，一律由子查询现算
 * （同 M20 累计已发件数求和、M62 盘点 {@code counted_count} 的反例教训）。
 * {@code lineCount} 是导入快照，落列。
 */
public record BankStatementRow(
        Long id,
        String batchNo,
        Long accountId,
        String accountCode,
        String accountName,
        LocalDate periodFrom,
        LocalDate periodTo,
        Integer lineCount,
        Long matchedCount,
        BigDecimal statementBalance,
        Integer status,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime settledAt,
        String remark) {
}
