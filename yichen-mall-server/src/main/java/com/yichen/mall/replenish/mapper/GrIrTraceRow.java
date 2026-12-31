package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * GR/IR 差额溯源一行（M83）——一张到货单。
 *
 * <p>列顺序必须与 {@code PurchaseInvoiceQueryMapper.selectGrIrRows} 逐列一致
 * （MyBatis 映射 record 走<b>位置自动映射、不认别名</b>）。
 *
 * <p>只带原始数，不带派生值：未开票 / 超开票 / 状态 / 账龄都由 {@code GrIrTraceService} 现算，
 * 保证「口径只写一遍」。
 */
public record GrIrTraceRow(
        Long receiptId,
        String receiptNo,
        LocalDateTime arrivedAt,
        Long supplierId,
        String supplierName,
        BigDecimal payableAmount,
        BigDecimal invoicedAmount,
        BigDecimal redAmount,
        int invoiceCount,
        int missingCostRows) {
}
