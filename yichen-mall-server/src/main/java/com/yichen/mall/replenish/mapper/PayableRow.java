package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 应付列表行（M71）：一条 = 一张到货单（一条应付）。
 *
 * <p><b>列顺序必须与字段声明顺序逐列一致</b>：MyBatis 给 record 做位置自动映射，不认 {@code AS} 别名
 * （M53 踩过：列错位会把名字塞进 id）。改 select 时先对齐这里。
 *
 * <p>状态、未付、逾期都不落列，由 {@code PayableService} 用 {@code dueDate / payableAmount / paidAmount}
 * 现算——SQL 只负责取数，口径写在 Java 里才可单测。
 */
public record PayableRow(
        Long receiptId,
        String receiptNo,
        String replenishNo,
        Long supplierId,
        String supplierName,
        LocalDateTime arrivedAt,
        /** 账期天数（到货时快照；历史单按 30 算） */
        Integer paymentDays,
        LocalDate dueDate,
        /** 应付金额：一行缺价即 null（与 M61 到货金额同口径）；全拒收单为 0 */
        BigDecimal payableAmount,
        /** 有效付款单的冲销合计 */
        BigDecimal paidAmount,
        /** 入库行里缺成本价的行数（> 0 时金额算不全） */
        Integer missingCostRows) {
}
