package com.yichen.mall.replenish.mapper;

/**
 * 发票号（M80 付款记录展示「冲的是哪张票」）：一行 = 一张发票的票号。
 *
 * <p>列顺序必须与 {@code SELECT} 逐列一致（record 位置映射）。
 */
public record InvoiceNoRow(
        Long id,
        String invoiceNo) {
}
