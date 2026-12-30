package com.yichen.mall.replenish.mapper;

/**
 * 到货单的「未付清票数」（M80 台账发票列小字）：一行 = 一张到货单上有几张有效票还没付清。
 *
 * <p>判据按<b>票对</b>：该票在这张单上的开票额 &gt; 该票对已付（只算有效付款单）；
 * 一张票跨多张单时，各单各自判，不互相抵消。
 *
 * <p>列顺序必须与 {@code SELECT} 逐列一致（record 位置映射）。
 */
public record ReceiptUnpaidInvoiceRow(
        Long receiptId,
        int unpaidCount) {
}
