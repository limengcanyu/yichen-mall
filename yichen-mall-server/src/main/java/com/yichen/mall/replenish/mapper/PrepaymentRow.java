package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 预付单行（M84，列表 / 详情单头共用）。
 *
 * <p>{@code balance} <b>不落库</b>：{@code amount − usedAmount} 现算，见 {@link #balance()}。
 * {@code applyCount} 是子查询现算的冲抵明细条数，只用于列表展示「冲过几次」。
 */
public record PrepaymentRow(
        Long id,
        String prepayNo,
        Long supplierId,
        String supplierName,
        BigDecimal amount,
        BigDecimal usedAmount,
        LocalDate payDate,
        Long accountId,
        String accountName,
        Integer method,
        Integer status,
        LocalDateTime voidedAt,
        String voidReason,
        String remark,
        String createdBy,
        LocalDateTime createdAt,
        Long applyCount) {

    /** 可用余额 = 总额 − 已冲抵（不落列）。 */
    public BigDecimal balance() {
        BigDecimal total = amount == null ? BigDecimal.ZERO : amount;
        BigDecimal used = usedAmount == null ? BigDecimal.ZERO : usedAmount;
        return total.subtract(used).setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
