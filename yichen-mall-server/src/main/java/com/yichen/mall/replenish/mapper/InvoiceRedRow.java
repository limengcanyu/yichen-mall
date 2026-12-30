package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 票维度的已红冲合计（M82）。
 *
 * <p>列顺序必须与 {@code PurchaseInvoiceRedMapper.selectRedByInvoices} 的 {@code SELECT} 一致。
 */
public record InvoiceRedRow(Long invoiceId, BigDecimal redAmount) {
}
