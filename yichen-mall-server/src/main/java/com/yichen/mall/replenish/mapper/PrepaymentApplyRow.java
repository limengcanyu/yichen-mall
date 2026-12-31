package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 预付冲抵明细行（M84 详情用）。
 *
 * <p>{@code paymentStatus} 与 {@code paymentVoidedAt} 顺着付款单取：撤销的付款不算有效冲抵，
 * 明细行保留但要在页面上标注「已撤销」，不能假装没冲过。
 */
public record PrepaymentApplyRow(
        Long id,
        Long paymentId,
        String paymentNo,
        BigDecimal amount,
        LocalDateTime appliedAt,
        Integer paymentStatus,
        LocalDateTime paymentVoidedAt) {
}
