package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 账户流水行（M72）：付款单粒度，含已撤销行（撤销也要在流水里，否则账面差额查不出原因）。 */
public record AccountFlowRow(
        Long paymentId,
        String paymentNo,
        LocalDateTime paidAt,
        BigDecimal amount,
        Long supplierId,
        String supplierName,
        Integer method,
        Integer status,
        LocalDateTime voidedAt,
        String voidReason,
        String remark,
        Long itemCount) {
}
