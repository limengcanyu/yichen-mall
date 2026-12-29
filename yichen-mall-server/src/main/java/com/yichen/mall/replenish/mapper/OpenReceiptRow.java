package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 「可开票到货单」一行（M77）。
 *
 * <p>列顺序必须与 {@code PurchaseInvoiceQueryMapper} 的 select 逐列一致——MyBatis 映射 record
 * 走<b>位置自动映射、不认别名</b>（M53 的坑）。
 *
 * <p>缺价（入库明细没有成本价）时 {@code payableAmount} / {@code openAmount} 为 {@code null}，
 * 这类到货单<b>禁止开票</b>（金额还没算出来，开多少都是猜的），页面按「金额待补」展示。
 */
public record OpenReceiptRow(
        Long receiptId,
        String receiptNo,
        LocalDateTime arrivedAt,
        Long supplierId,
        String supplierName,
        BigDecimal payableAmount,
        BigDecimal invoicedAmount,
        BigDecimal openAmount,
        int missingCostRows) {
}
