package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 预付退回单行（M85，详情里的「退回记录」与撤销后回显共用）。
 *
 * <p>金额就是退回额本身，没有第二个派生数：可退余额是<b>预付单</b>的属性
 * （{@code amount − used − refunded}），不挂在退回行上。
 */
public record PrepaymentRefundRow(
        Long id,
        String refundNo,
        Long prepaymentId,
        String prepayNo,
        Long supplierId,
        String supplierName,
        BigDecimal amount,
        LocalDate refundDate,
        Long accountId,
        String accountName,
        Integer method,
        Integer status,
        LocalDateTime voidedAt,
        String voidReason,
        String remark,
        String createdBy,
        LocalDateTime createdAt) {
}
