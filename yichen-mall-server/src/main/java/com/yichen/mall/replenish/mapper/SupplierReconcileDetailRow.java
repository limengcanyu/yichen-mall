package com.yichen.mall.replenish.mapper;

import java.time.LocalDateTime;

/**
 * 供应商对账的明细行（M60）：一条到货明细行。
 *
 * <p><b>列顺序必须与字段声明顺序逐列一致</b>（位置映射，见 {@link SupplierReconcileRow}）。
 * {@code receivedQty} 是 {@code qualified_qty + conceded_qty} 的现算值，不是补货明细上的列。
 */
public record SupplierReconcileDetailRow(
        /** 到货明细行 ID（翻页稳定键） */
        Long itemId,
        String receiptNo,
        LocalDateTime receiptCreatedAt,
        String replenishNo,
        Long supplierId,
        String supplierName,
        Long skuId,
        String skuNo,
        String skuName,
        Integer arrivedQty,
        Integer receivedQty,
        Integer rejectedQty,
        Integer returnedQty) {
}
