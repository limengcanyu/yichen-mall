package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 供应商对账的汇总行（M60）。
 *
 * <p><b>列顺序必须与字段声明顺序逐列一致</b>：MyBatis 给 record 做的是位置自动映射，
 * 不认 {@code AS} 别名（M53 踩过：列错位会把 {@code supplier_name} 塞进 {@code supplierId}，
 * 运行时报 {@code Cannot determine value type}）。改 select 时先对齐这里。
 *
 * <p>{@code supplierId} 为空表示这张补货单下单时没挂供应商（归「未指定供应商」一组）。
 */
public record SupplierReconcileRow(
        Long supplierId,
        String supplierName,
        /** 到货件数：Σ arrived_qty（= 合格 + 让步 + 拒收） */
        Integer arrivedQty,
        /** 入库件数：Σ (qualified_qty + conceded_qty)，决定 stock 的只有这两个数 */
        Integer receivedQty,
        /** 拒收件数：Σ rejected_qty */
        Integer rejectedQty,
        /** 已退件数：Σ returned_qty（M59 额度唯一计数列） */
        Integer returnedQty,
        /** 到货批次数（distinct 到货单） */
        Integer receiptCount,
        /** 涉及补货单数（distinct 补货单） */
        Integer orderCount,
        /** 涉及 SKU 数（distinct sku_id） */
        Integer skuCount,
        /** 入库金额（M61）：Σ (合格 + 让步) × 快照成本价；该供应商没有任何有价行时为 null */
        BigDecimal receivedAmount,
        /** 拒收金额（M61）：Σ 拒收 × 快照成本价（损失参考，不进应付） */
        BigDecimal rejectedAmount,
        /** 退货金额（M61）：Σ 已退 × 快照成本价（参考；拒收件从未入库，不冲减应付） */
        BigDecimal returnedAmount,
        /** 缺成本价的行数（M61）：这些行不计入金额 */
        Integer missingCostCount) {
}
