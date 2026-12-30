package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 「发票 × 到货单」票对（M80 票级付款核销）。
 *
 * <p>一行 = 一张有效发票在某一到货单上的开票额，加该票对已付与所在到货单的应付口径：
 * {@code invoiceAmount} 是该票在该单的开票额（不含税）；{@code pairPaidAmount} 是该票对已付
 * （只算有效付款单）；{@code payableAmount} 是该到货单应付（缺价时为 null）；
 * {@code invoicedAmount} 是该到货单有效票合计；{@code receiptPaidAmount} 是该到货单已付合计
 * （含 M79 及以前的历史无票付款）。
 *
 * <p>可付上限<b>不在这里算</b>：由 Service 用 M79 的单级 {@code invoiceCapOf} 与 M80 的票级上限现算，
 * SQL 只把原料取回来（同 M79「金额口径只写一份」）。
 *
 * <p>列顺序必须与 {@code SELECT} 逐列一致（record 位置映射）。
 */
public record PaymentPairRow(
        Long receiptId,
        String receiptNo,
        LocalDateTime arrivedAt,
        Long supplierId,
        String supplierName,
        Long invoiceId,
        String invoiceNo,
        LocalDate invoiceDate,
        BigDecimal invoiceAmount,
        BigDecimal pairPaidAmount,
        BigDecimal payableAmount,
        BigDecimal invoicedAmount,
        BigDecimal receiptPaidAmount) {
}
