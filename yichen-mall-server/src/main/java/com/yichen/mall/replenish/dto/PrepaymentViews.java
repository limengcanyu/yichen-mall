package com.yichen.mall.replenish.dto;

import com.yichen.mall.common.api.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 预付账款的响应视图（M84，M85 加退回）。
 *
 * <p>余额一律由服务层现算，前端不做减法：{@code balance = amount − usedAmount − refundedAmount}，
 * {@code refundable} 与它同值但语义不同（「还能退回多少」）。页面上「总额 − 已冲抵 − 已退回 = 可退」
 * 必须与后端同一算式，否则四舍五入位置不同会差一分。
 */
public final class PrepaymentViews {

    private PrepaymentViews() {
    }

    /** 列表行。 */
    public record View(
            @Schema(description = "预付单 ID") Long id,
            @Schema(description = "预付单号：PP+yyyyMMdd+6 位", example = "PP20261231000001") String prepayNo,
            @Schema(description = "供应商 ID") Long supplierId,
            @Schema(description = "供应商名称（快照）") String supplierName,
            @Schema(description = "预付总额") BigDecimal amount,
            @Schema(description = "已冲抵合计") BigDecimal usedAmount,
            @Schema(description = "已退回合计") BigDecimal refundedAmount,
            @Schema(description = "可用余额 = 总额 − 已冲抵 − 已退回") BigDecimal balance,
            @Schema(description = "可退余额（与可用余额同值，语义为「还能退回多少」）") BigDecimal refundable,
            @Schema(description = "付款业务日期") LocalDate payDate,
            @Schema(description = "资金账户 ID（空 = 未归户）") Long accountId,
            @Schema(description = "账户名称快照") String accountName,
            @Schema(description = "付款方式 1/2/3") Integer method,
            @Schema(description = "付款方式文案") String methodLabel,
            @Schema(description = "状态 1 有效 / 2 已用完 / 3 已作废 / 4 已退回") Integer status,
            @Schema(description = "状态文案") String statusLabel,
            @Schema(description = "作废时间") LocalDateTime voidedAt,
            @Schema(description = "作废原因") String voidReason,
            @Schema(description = "备注") String remark,
            @Schema(description = "登记人") String createdBy,
            @Schema(description = "登记时间") LocalDateTime createdAt,
            @Schema(description = "冲抵明细条数（含已撤销的付款单）") Long applyCount,
            @Schema(description = "退回记录条数（含已撤销的退回单）") Long refundCount) {

        /** M85 之前（无退回列）的兼容构造：{@code refundedAmount = 0}、{@code refundable = balance}。 */
        public View(Long id, String prepayNo, Long supplierId, String supplierName,
                    BigDecimal amount, BigDecimal usedAmount, BigDecimal balance, LocalDate payDate,
                    Long accountId, String accountName, Integer method, String methodLabel,
                    Integer status, String statusLabel, LocalDateTime voidedAt, String voidReason,
                    String remark, String createdBy, LocalDateTime createdAt, Long applyCount) {
            this(id, prepayNo, supplierId, supplierName, amount, usedAmount, BigDecimal.ZERO, balance,
                    balance, payDate, accountId, accountName, method, methodLabel, status,
                    statusLabel, voidedAt, voidReason, remark, createdBy, createdAt, applyCount, 0L);
        }
    }

    /** 一条冲抵明细：撤销的付款也列出来，{@code paymentVoided = true} 标注。 */
    public record Apply(
            @Schema(description = "明细 ID") Long id,
            @Schema(description = "付款单 ID") Long paymentId,
            @Schema(description = "付款单号") String paymentNo,
            @Schema(description = "本次冲抵额") BigDecimal amount,
            @Schema(description = "冲抵时间（= 付款时间）") LocalDateTime appliedAt,
            @Schema(description = "付款单状态 0 有效 / 1 已撤销") Integer paymentStatus,
            @Schema(description = "付款单是否已撤销（撤销的冲抵不计入已冲抵合计）") boolean paymentVoided,
            @Schema(description = "付款单撤销时间") LocalDateTime paymentVoidedAt) {
    }

    /**
     * 一条退回记录（M85）：撤销的也列出来，靠 {@code statusLabel} / {@code voidReason} 区分。
     *
     * <p>{@code amount} 恒为正；「退回」在账户余额里是<b>流入</b>，符号由账户侧处理，视图不带负号。
     */
    public record Refund(
            @Schema(description = "退回单 ID") Long id,
            @Schema(description = "退回单号：PR+yyyyMMdd+6 位", example = "PR20270101000001") String refundNo,
            @Schema(description = "所属预付单 ID") Long prepaymentId,
            @Schema(description = "所属预付单号") String prepayNo,
            @Schema(description = "供应商 ID") Long supplierId,
            @Schema(description = "供应商名称（快照）") String supplierName,
            @Schema(description = "退回金额") BigDecimal amount,
            @Schema(description = "退回业务日期") LocalDate refundDate,
            @Schema(description = "收款账户 ID（空 = 未归户）") Long accountId,
            @Schema(description = "账户名称快照") String accountName,
            @Schema(description = "退回方式 1/2/3") Integer method,
            @Schema(description = "退回方式文案") String methodLabel,
            @Schema(description = "状态 0 有效 / 1 已撤销") Integer status,
            @Schema(description = "状态文案") String statusLabel,
            @Schema(description = "撤销时间") LocalDateTime voidedAt,
            @Schema(description = "撤销原因") String voidReason,
            @Schema(description = "备注") String remark,
            @Schema(description = "登记人") String createdBy,
            @Schema(description = "登记时间") LocalDateTime createdAt) {
    }

    /** 详情：单头 + 冲抵明细 + 退回记录。 */
    public record Detail(
            @Schema(description = "预付单头") View prepayment,
            @Schema(description = "冲抵明细，按冲抵时间倒序") List<Apply> applies,
            @Schema(description = "退回记录，按退回日期倒序") List<Refund> refunds) {

        /** M85 之前（无退回）的兼容构造：{@code refunds = 空列表}。 */
        public Detail(View prepayment, List<Apply> applies) {
            this(prepayment, applies, List.of());
        }
    }

    /** 六数 KPI（列表页与汇总页共用）。 */
    public record Totals(
            @Schema(description = "有效预付总额（status 1/2）") BigDecimal totalAmount,
            @Schema(description = "已冲抵合计") BigDecimal usedAmount,
            @Schema(description = "已退回合计") BigDecimal refundedAmount,
            @Schema(description = "可用余额") BigDecimal balance,
            @Schema(description = "有效预付单数") long activeCount,
            @Schema(description = "本月新增预付（按业务日期，作废不计）") BigDecimal monthAmount) {

        /** M85 之前的五数兼容构造：{@code refundedAmount = 0}。 */
        public Totals(BigDecimal totalAmount, BigDecimal usedAmount, BigDecimal balance,
                      long activeCount, BigDecimal monthAmount) {
            this(totalAmount, usedAmount, BigDecimal.ZERO, balance, activeCount, monthAmount);
        }
    }

    /** 列表响应：分页 + 全店六数。 */
    public record ListView(
            @Schema(description = "分页结果") PageResult<View> page,
            @Schema(description = "全店六数（不受筛选影响）") Totals totals) {
    }

    /** 供应商级汇总行。 */
    public record SupplierTotal(
            @Schema(description = "供应商 ID") Long supplierId,
            @Schema(description = "供应商名称") String supplierName,
            @Schema(description = "预付总额") BigDecimal totalAmount,
            @Schema(description = "已冲抵") BigDecimal usedAmount,
            @Schema(description = "已退回") BigDecimal refundedAmount,
            @Schema(description = "可用余额") BigDecimal balance,
            @Schema(description = "有效预付单数") long activeCount,
            @Schema(description = "最近一次预付业务日期") LocalDate lastPayDate) {

        /** M85 之前的兼容构造：{@code refundedAmount = 0}。 */
        public SupplierTotal(Long supplierId, String supplierName, BigDecimal totalAmount,
                             BigDecimal usedAmount, BigDecimal balance, long activeCount,
                             LocalDate lastPayDate) {
            this(supplierId, supplierName, totalAmount, usedAmount, BigDecimal.ZERO, balance,
                    activeCount, lastPayDate);
        }
    }

    /** 汇总响应：供应商行 + 合计行。 */
    public record Summary(
            @Schema(description = "供应商级汇总，按余额倒序") List<SupplierTotal> suppliers,
            @Schema(description = "合计（= 各行累加）") Totals totals) {
    }
}
