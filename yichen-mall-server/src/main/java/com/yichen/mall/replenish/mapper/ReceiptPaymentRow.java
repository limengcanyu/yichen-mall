package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 应付详情里的付款记录行（M71）：含已撤销的（状态 1），页面上置灰显示。
 *
 * <p>列顺序必须与字段声明顺序逐列一致（record 位置映射）。
 */
public record ReceiptPaymentRow(
        Long paymentId,
        String paymentNo,
        LocalDateTime paidAt,
        BigDecimal amount,
        Integer method,
        /** 0 有效 1 已撤销 */
        Integer status,
        String remark,
        LocalDateTime voidedAt,
        String voidReason,
        String createdBy) {
}
