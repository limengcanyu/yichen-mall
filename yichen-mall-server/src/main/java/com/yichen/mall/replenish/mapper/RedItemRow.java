package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 红冲明细行（M82，只读视图用）。
 *
 * <p>列顺序必须与 {@code PurchaseInvoiceRedMapper.selectItems} 的 {@code SELECT} 一致。
 */
public record RedItemRow(Long redId, String receiptNo, BigDecimal amount) {
}
