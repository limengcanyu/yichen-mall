package com.yichen.mall.replenish.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 供应商质量分级（M70）的 SQL 结果行，**位置映射**（record 构造器顺序必须与 {@code @Select} 的列顺序一致）。
 *
 * <p>与 M69 的差别：M69 逐单（及时性是单级事实），本版<b>逐到货明细行</b>
 * （质量三分只有明细行同时带 {@code qualified_qty / conceded_qty / rejected_qty}）。
 *
 * <p>供应商名称一律取补货单上的<b>快照</b>（{@code MAX(supplier_name)}），不 join {@code pms_supplier} 现值：
 * 改名不回刷历史，与 M57/M69 的快照语义一致。
 */
public final class SupplierQualityRows {

    private SupplierQualityRows() {
    }

    /**
     * 窗口内按供应商聚合的三分件数、退货处理与入库金额。
     *
     * <p>{@code receivedAmount} 保持 {@code NULL} 语义（缺价行不计入，同 M61「空 ≠ 0」）；
     * {@code missingCostRows} 只统计<b>有入库件</b>（合格 + 让步 &gt; 0）且缺价的行——拒收件本来就不进金额，不该算缺价。
     */
    public record SupplierQtyRow(
            Long supplierId,
            String supplierName,
            Integer arrivedQty,
            Integer qualifiedQty,
            Integer concededQty,
            Integer rejectedQty,
            Integer returnedQty,
            BigDecimal receivedAmount,
            Integer missingCostRows) {
    }

    /** 分月三分件数（窗口内的到货明细行按自然月归集）。 */
    public record MonthQualityRow(
            String month,
            Integer arrivedQty,
            Integer qualifiedQty,
            Integer concededQty,
            Integer rejectedQty,
            Integer returnedQty) {
    }

    /**
     * 一条到货明细行：详情清单与「质量最差」排行共用。
     *
     * <p>{@code skuNo} / {@code skuName} 取到货明细自己的快照（V37 就存了，不 join {@code pms_sku}）。
     */
    public record QualityLineRow(
            String replenishNo,
            Long supplierId,
            String supplierName,
            String skuNo,
            String skuName,
            LocalDateTime arrivedAt,
            Integer arrivedQty,
            Integer qualifiedQty,
            Integer concededQty,
            Integer rejectedQty,
            Integer returnedQty,
            BigDecimal amount) {
    }
}
