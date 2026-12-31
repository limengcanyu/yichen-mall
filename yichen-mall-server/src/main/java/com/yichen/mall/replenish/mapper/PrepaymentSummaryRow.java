package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 供应商级预付汇总行（M84 {@code GET /api/admin/prepayments/summary}）。
 *
 * <p>口径：只算 {@code status IN (1, 2)}（有效 / 已用完），作废单不计。
 * {@code balance} 是查询时刻的实时余额（{@code Σ(amount − used_amount)}），不是期末快照。
 */
public record PrepaymentSummaryRow(
        Long supplierId,
        String supplierName,
        BigDecimal totalAmount,
        BigDecimal usedAmount,
        BigDecimal balance,
        Long activeCount,
        LocalDate lastPayDate) {
}
