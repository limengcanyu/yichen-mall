package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 发票区间汇总（M77）：有效发票张数与三个金额。
 *
 * <p>{@code amount} 是不含税合计、{@code taxAmount} 是税额合计、{@code totalAmount} 是价税合计；
 * 恒等式 {@code totalAmount = amount + taxAmount} 由 SQL 直接 SUM 三列得到，
 * 每张发票落库时已按同一算式算定，故合计天然成立（e2e 逐点断言）。
 */
public record InvoiceSummaryRow(
        long invoiceCount,
        BigDecimal amount,
        BigDecimal taxAmount,
        BigDecimal totalAmount) {
}
