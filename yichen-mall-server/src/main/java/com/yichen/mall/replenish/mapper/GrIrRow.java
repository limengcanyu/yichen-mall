package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 票维度窗口汇总（M79 见票付款）：应付被有效发票覆盖了多少、还压着多少没票、压了多久。
 *
 * <p>与 {@code PayableViews.GrIr} 一一对应；列顺序与
 * {@code PurchaseInvoiceQueryMapper#selectReceiptInvoiceTotals} 一致（record 位置映射）。
 * 五个金额/计数列在 SQL 里逐列 {@code COALESCE}（基本类型空集会抛 {@code ReflectionException}，M68 的教训）。
 */
public record GrIrRow(
        BigDecimal invoicedAmount,
        BigDecimal openAmount,
        int openCount,
        BigDecimal over30Amount,
        int over30Count) {
}
