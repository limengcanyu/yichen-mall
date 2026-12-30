package com.yichen.mall.replenish.mapper;

/**
 * 到货单最近一张有效发票的票号（M79，台账「发票」列用）。
 *
 * <p>按 {@code inv.id DESC} 取，Service 取每张到货单的首条；
 * 列顺序与 {@code PurchaseInvoiceQueryMapper#selectReceiptInvoiceNos} 一致（record 位置映射）。
 */
public record ReceiptInvoiceNoRow(Long receiptId, String invoiceNo) {
}
