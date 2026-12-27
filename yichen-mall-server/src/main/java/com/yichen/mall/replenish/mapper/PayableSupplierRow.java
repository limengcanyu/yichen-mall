package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;

/**
 * 应付的供应商汇总行（M71），summary 的供应商排行与总计共用。
 *
 * <p>列顺序必须与字段声明顺序逐列一致（record 位置映射）。
 *
 * <p>{@code supplierId} 为空 = 补货单下单时没挂供应商（归「未指定供应商」一组，与 M60/M69/M70 同义）。
 * 五个账龄桶只统计未付金额，合计恒等于 {@code unpaidAmount}。
 */
public record PayableSupplierRow(
        Long supplierId,
        String supplierName,
        /** 应付合计（缺价单不计入，另见 pendingCostCount） */
        BigDecimal payableAmount,
        BigDecimal paidAmount,
        /** 未付合计 = Σ (应付 − 已付)，只算金额已知的单 */
        BigDecimal unpaidAmount,
        /** 逾期未付金额（今天 > 到期日 且未付 > 0） */
        BigDecimal overdueAmount,
        Integer overdueCount,
        /** 最长逾期天数（无逾期为 null） */
        Integer maxOverdueDays,
        Integer receiptCount,
        /** 金额待补的单数（一行缺价即整单算不出金额） */
        Integer pendingCostCount,
        BigDecimal notDue,
        BigDecimal d0to30,
        BigDecimal d31to60,
        BigDecimal d61to90,
        BigDecimal d90plus) {
}
