package com.yichen.mall.replenish.dto;

import com.yichen.mall.common.api.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 预付账款的响应视图（M84）。
 *
 * <p>余额一律由服务层现算（{@code amount − usedAmount}），前端不做减法：
 * 页面上「总额 − 已冲抵 = 余额」三格必须与后端同一算式，否则四舍五入位置不同会差一分。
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
            @Schema(description = "可用余额 = 总额 − 已冲抵") BigDecimal balance,
            @Schema(description = "付款业务日期") LocalDate payDate,
            @Schema(description = "资金账户 ID（空 = 未归户）") Long accountId,
            @Schema(description = "账户名称快照") String accountName,
            @Schema(description = "付款方式 1/2/3") Integer method,
            @Schema(description = "付款方式文案") String methodLabel,
            @Schema(description = "状态 1 有效 / 2 已用完 / 3 已作废") Integer status,
            @Schema(description = "状态文案") String statusLabel,
            @Schema(description = "作废时间") LocalDateTime voidedAt,
            @Schema(description = "作废原因") String voidReason,
            @Schema(description = "备注") String remark,
            @Schema(description = "登记人") String createdBy,
            @Schema(description = "登记时间") LocalDateTime createdAt,
            @Schema(description = "冲抵明细条数（含已撤销的付款单）") Long applyCount) {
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

    /** 详情：单头 + 冲抵明细。 */
    public record Detail(
            @Schema(description = "预付单头") View prepayment,
            @Schema(description = "冲抵明细，按冲抵时间倒序") List<Apply> applies) {
    }

    /** 五数 KPI（列表页与汇总页共用）。 */
    public record Totals(
            @Schema(description = "有效预付总额（status 1/2）") BigDecimal totalAmount,
            @Schema(description = "已冲抵合计") BigDecimal usedAmount,
            @Schema(description = "可用余额") BigDecimal balance,
            @Schema(description = "有效预付单数") long activeCount,
            @Schema(description = "本月新增预付（按业务日期，作废不计）") BigDecimal monthAmount) {
    }

    /** 列表响应：分页 + 全店五数。 */
    public record ListView(
            @Schema(description = "分页结果") PageResult<View> page,
            @Schema(description = "全店五数（不受筛选影响）") Totals totals) {
    }

    /** 供应商级汇总行。 */
    public record SupplierTotal(
            @Schema(description = "供应商 ID") Long supplierId,
            @Schema(description = "供应商名称") String supplierName,
            @Schema(description = "预付总额") BigDecimal totalAmount,
            @Schema(description = "已冲抵") BigDecimal usedAmount,
            @Schema(description = "可用余额") BigDecimal balance,
            @Schema(description = "有效预付单数") long activeCount,
            @Schema(description = "最近一次预付业务日期") LocalDate lastPayDate) {
    }

    /** 汇总响应：供应商行 + 合计行。 */
    public record Summary(
            @Schema(description = "供应商级汇总，按余额倒序") List<SupplierTotal> suppliers,
            @Schema(description = "合计（= 各行累加）") Totals totals) {
    }
}
