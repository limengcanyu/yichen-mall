package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 预付单行（M84，M85 起带「已退回」；列表 / 详情单头共用）。
 *
 * <p>{@code balance} 与 {@code refundable} <b>都不落库</b>：{@code amount − used − refunded} 现算，
 * 见 {@link #balance()}。两者算式相同、用途不同——{@code balance} 是「还挂在供应商那里的钱」，
 * {@code refundable} 是「这张单还能退回多少」（能不能<b>冲抵</b>看的也是它）。
 * {@code applyCount / refundCount} 是子查询现算的条数（含已撤销的），只用于列表展示。
 */
public record PrepaymentRow(
        Long id,
        String prepayNo,
        Long supplierId,
        String supplierName,
        BigDecimal amount,
        BigDecimal usedAmount,
        BigDecimal refundedAmount,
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
        Long applyCount,
        Long refundCount) {

    /**
     * M85 之前（无退回列）的调用点兼容构造：{@code refundedAmount = 0}、{@code refundCount = 0}。
     *
     * <p>老单测与部分视图还在用 17 参；口径上与「从未退回」完全等价，不需要单独分支。
     */
    public PrepaymentRow(Long id, String prepayNo, Long supplierId, String supplierName,
                         BigDecimal amount, BigDecimal usedAmount, LocalDate payDate,
                         Long accountId, String accountName, Integer method, Integer status,
                         LocalDateTime voidedAt, String voidReason, String remark, String createdBy,
                         LocalDateTime createdAt, Long applyCount) {
        this(id, prepayNo, supplierId, supplierName, amount, usedAmount, BigDecimal.ZERO, payDate,
                accountId, accountName, method, status, voidedAt, voidReason, remark, createdBy,
                createdAt, applyCount, 0L);
    }

    /** 还挂在供应商那里的钱 = 总额 − 已冲抵 − 已退回（不落列）。 */
    public BigDecimal balance() {
        return nz(amount).subtract(nz(usedAmount)).subtract(nz(refundedAmount))
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** 可退余额：与 {@link #balance()} 同一算式，单独给前端一个语义明确的字段名。 */
    public BigDecimal refundable() {
        return balance();
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
