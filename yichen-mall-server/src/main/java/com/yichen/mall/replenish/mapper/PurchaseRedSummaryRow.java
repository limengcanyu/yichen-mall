package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 区间红冲合计（M82）。
 *
 * <p>列顺序必须与 {@code PurchaseInvoiceQueryMapper.selectRedSummary} 的 {@code SELECT} 一致。
 */
public record PurchaseRedSummaryRow(long redCount, BigDecimal redAmount, BigDecimal redTaxAmount) {
}
