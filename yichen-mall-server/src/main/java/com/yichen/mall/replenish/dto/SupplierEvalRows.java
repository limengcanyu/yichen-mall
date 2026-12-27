package com.yichen.mall.replenish.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 供应商交付绩效（M69）的 SQL 结果行，**位置映射**（record 构造器顺序必须与 {@code @Select} 的列顺序一致）。
 *
 * <p>只有「逐单」「在途」「分月」三类需要单独的行结构；供应商级件数与金额复用 M60 对账那条按供应商聚合的 SQL
 * （{@code SupplierReconcileQueryMapper.summarize}），保证绩效页与对账页的数字同源。
 */
public final class SupplierEvalRows {

    private SupplierEvalRows() {
    }

    /**
     * 一张「窗口内有到货」的补货单（一单一行）。
     *
     * <p>{@code firstArrivedAt} 是该单**全量**到货记录里最早的到货时间（不受窗口截断）：
     * 否则「上月末到货、本月补到」会被判成本月首到货而虚高准时率。
     *
     * <p>{@code expectedDate} 为空表示未约定交期，该单不进准时率分母。
     *
     * <p>件数与金额是**该单全量**（不按窗口截断），只用于详情页逐单展示；
     * 供应商级与合计级一律取 M60 的窗口口径，所以「逐单求和」不必等于「供应商行」。
     */
    public record EvalOrderRow(
            Long orderId,
            String replenishNo,
            Long supplierId,
            String supplierName,
            LocalDateTime orderedAt,
            LocalDate expectedDate,
            LocalDateTime firstArrivedAt,
            Integer arrivedQty,
            Integer receivedQty,
            Integer rejectedQty,
            BigDecimal receivedAmount) {
    }

    /** 在途单：已下单但一条到货记录都没有（不进准时率分母）。 */
    public record PendingRow(
            Long supplierId,
            String supplierName,
            Integer pendingCount) {
    }

    /** 分月件数（与 M60 同源：窗口内的到货明细行按自然月归集）。 */
    public record MonthQtyRow(
            String month,
            Integer arrivedQty,
            Integer receivedQty,
            Integer rejectedQty,
            BigDecimal receivedAmount) {
    }
}
