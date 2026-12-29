package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 单张到货单的开票口径（M77）：归属供应商、入库金额、已开票金额、缺价行数。
 *
 * <p>登记发票的额度校验与发票详情的「开票前待开」都由这一条查出来，避免两处各写一套 SQL。
 * 列顺序与 {@code PurchaseInvoiceQueryMapper#selectReceiptAmounts} 一致（record 位置映射）。
 */
public record ReceiptAmountRow(
        Long receiptId,
        String receiptNo,
        Long supplierId,
        BigDecimal payableAmount,
        BigDecimal invoicedAmount,
        int missingCostRows) {
}
