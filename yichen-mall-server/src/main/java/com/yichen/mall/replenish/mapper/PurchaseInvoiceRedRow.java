package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 红冲记录行（M82，只读视图用）。
 *
 * <p>列顺序必须与 {@code PurchaseInvoiceRedMapper.selectByInvoice} 的 {@code SELECT} 一致
 * （record 位置映射，加字段就要同步改 SQL）。
 */
public record PurchaseInvoiceRedRow(Long id, String redNo, String invoiceNo, String supplierName,
                                   String redInvoiceNo, LocalDate redDate, BigDecimal amount,
                                   BigDecimal taxRate, BigDecimal taxAmount, Integer itemCount,
                                   String reason, String remark, String createdBy, LocalDateTime createdAt) {
}
