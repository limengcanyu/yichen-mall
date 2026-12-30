package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 付款冲销明细行（M71，付款记录展开用）。
 *
 * <p>列顺序必须与字段声明顺序逐列一致（record 位置映射）。
 */
public record PaymentItemRow(
        Long id,
        Long receiptId,
        String receiptNo,
        Long invoiceId,
        String invoiceNo,
        BigDecimal amount) {
}
