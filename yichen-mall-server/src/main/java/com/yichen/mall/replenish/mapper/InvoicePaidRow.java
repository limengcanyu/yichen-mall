package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 发票维度的已付口径（M80）：一行 = 一张发票当前的有效付款合计。
 *
 * <p>{@code paidAmount} 只算有效付款单（{@code pms_payment.status = 0}），撤销后自动回落；
 * 未付与付款状态由 Service 用票额现算（{@code 已付 ≥ 票额} 即已付清），表里不存第二份真相。
 *
 * <p>列顺序必须与 {@code SELECT} 逐列一致（record 位置映射）。
 */
public record InvoicePaidRow(
        Long invoiceId,
        BigDecimal paidAmount) {
}
