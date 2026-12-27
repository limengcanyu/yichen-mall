package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 供应商交付绩效（M69）的返回结构。
 *
 * <p>三类数字口径：
 * <ol>
 *   <li><b>及时性按单</b>：{@code deliveredOrders} / {@code onTimeOrders} / {@code lateOrders} 都是补货单口径，
 *       首到货时间落进窗口才算；分批发货只看<b>首到货</b>（能开卖即可）。</li>
 *   <li><b>件数与金额按到货明细</b>：与 M60 对账同一条 SQL，落到窗口内的明细行才计，
 *       所以「绩效页的件数」与「对账页的件数」永远相等。</li>
 *   <li><b>比率是百分数</b>（{@code 66.67} 表示 66.67%），分母为 0 时为 {@code null} 而不是 0——
 *       「没有样本」与「0%」是两件事。</li>
 * </ol>
 */
public final class SupplierEvalViews {

    private SupplierEvalViews() {
    }

    /**
     * 一套指标（供应商行、合计行、详情页同一结构）。
     *
     * <p>{@code pendingOrders} 是**当前在途**（已下单且无任何到货记录），不属区间统计；
     * {@code withDueOrders} 是准时率的分母，{@code coverRate} 说明「有多少单真的约定了交期」。
     */
    public record Metrics(
            @Schema(description = "窗口内到货的补货单数", example = "8") Integer deliveredOrders,
            @Schema(description = "当前在途单数（已下单、无任何到货记录；不属区间）", example = "1") Integer pendingOrders,
            @Schema(description = "其中约定了承诺到货日的单数（准时率分母）", example = "6") Integer withDueOrders,
            @Schema(description = "其中准时到货的单数（首到货日 <= 交期，当天算准时）", example = "4") Integer onTimeOrders,
            @Schema(description = "准时率（百分数，分母为 0 时 null）", example = "66.67") BigDecimal onTimeRate,
            @Schema(description = "交期覆盖率 = 约定了交期的单 / 到货单（百分数）", example = "75.00") BigDecimal coverRate,
            @Schema(description = "超期单数（首到货晚于交期）", example = "2") Integer lateOrders,
            @Schema(description = "平均超期天数（只统计超期单；无超期为 null）", example = "3.50") BigDecimal avgLateDays,
            @Schema(description = "最大超期天数（无超期为 null）", example = "5") Integer maxLateDays,
            @Schema(description = "交付周期 P50（下单→首到货的天数）", example = "7") Integer p50Days,
            @Schema(description = "交付周期 P90", example = "15") Integer p90Days,
            @Schema(description = "到货件数（含拒收）", example = "120") Integer arrivedQty,
            @Schema(description = "入库件数（合格 + 让步）", example = "110") Integer receivedQty,
            @Schema(description = "拒收件数", example = "10") Integer rejectedQty,
            @Schema(description = "已退件数（M59 额度占用）", example = "6") Integer returnedQty,
            @Schema(description = "待退件数 = 拒收 − 已退（实时余额）", example = "4") Integer pendingReturnQty,
            @Schema(description = "拒收率（百分数，分母为到货件数）", example = "8.33") BigDecimal rejectRate,
            @Schema(description = "入库率（百分数）= 100 − 拒收率；不含单列让步率（对账聚合没有让步单列，"
                    + "为保证与对账页同源本版不拆）", example = "91.67") BigDecimal receiveRate,
            @Schema(description = "退货率 = 已退 / 拒收（百分数；无拒收时为 null）", example = "60.00") BigDecimal returnRate,
            @Schema(description = "入库金额（M61 口径，只累加有价行）", example = "9680.00") BigDecimal receivedAmount,
            @Schema(description = "缺成本价的到货明细行数（这些行没算进金额）", example = "0") Integer missingCostRows) {
    }

    /** 排行榜一行。{@code code} 为供应商编码（未指定供应商时为空串）。 */
    public record SupplierRow(
            @Schema(description = "供应商 ID，null 表示补货单未指定供应商") Long supplierId,
            @Schema(description = "供应商编码（未指定时为空）", example = "SUP0001") String code,
            @Schema(description = "供应商名称快照；未指定时为「未指定供应商」") String name,
            @Schema(description = "指标") Metrics metrics,
            @Schema(description = "关注标记：有超期单，或拒收率 > 5% 且到货 ≥ 100 件") Boolean watch) {
    }

    /** 汇总响应：区间 + 合计 + 排行榜。 */
    public record Summary(
            @Schema(description = "区间天数（30/90/180）", example = "90") Integer days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "区间起始日（含）", example = "2026-09-29") LocalDate start,
            @Schema(description = "区间结束日（含）", example = "2026-12-27") LocalDate end,
            @Schema(description = "全店合计（供应商行累加，比率与分位按合计值重算）") Metrics totals,
            @Schema(description = "供应商行：未指定最后 → 超期单 desc → 拒收率 desc → 入库金额 desc") List<SupplierRow> suppliers) {
    }

    /** 分月一行（自然月，按首到货归月）。 */
    public record MonthRow(
            @Schema(description = "月份 yyyy-MM", example = "2026-11") String month,
            @Schema(description = "该月到货的补货单数", example = "3") Integer deliveredOrders,
            @Schema(description = "其中准时单数", example = "2") Integer onTimeOrders,
            @Schema(description = "其中超期单数", example = "1") Integer lateOrders,
            @Schema(description = "该月拒收率（百分数，分母为该月到货件数）", example = "5.00") BigDecimal rejectRate,
            @Schema(description = "该月入库金额", example = "3200.00") BigDecimal receivedAmount) {
    }

    /** 单据清单一行。 */
    public record DetailOrder(
            @Schema(description = "补货单号", example = "RP20261110000012") String replenishNo,
            @Schema(description = "下单时间") LocalDateTime orderedAt,
            @Schema(description = "承诺到货日（空=未约定）") LocalDate expectedDate,
            @Schema(description = "首到货时间") LocalDateTime firstArrivedAt,
            @Schema(description = "超期天数（未超期或未约定交期为 0）", example = "3") Integer lateDays,
            @Schema(description = "该单到货件数（全量，不受窗口截断）", example = "40") Integer arrivedQty,
            @Schema(description = "该单拒收件数（全量）", example = "2") Integer rejectedQty,
            @Schema(description = "该单入库金额（全量；缺价时为 null）", example = "1672.00") BigDecimal receivedAmount) {
    }

    /** 单供应商详情。 */
    public record Detail(
            @Schema(description = "供应商 ID（null = 未指定供应商）") Long supplierId,
            @Schema(description = "供应商编码") String code,
            @Schema(description = "供应商名称") String name,
            @Schema(description = "区间天数", example = "90") Integer days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "该供应商指标") Metrics metrics,
            @Schema(description = "分月序列（按月份升序）") List<MonthRow> months,
            @Schema(description = "单据清单（首到货倒序，最多 50 条）") List<DetailOrder> orders,
            @Schema(description = "单据是否被截断（超过 50 条时为 true）") Boolean ordersTruncated) {
    }

    /** 超期最严重的一单。 */
    public record LateItem(
            @Schema(description = "补货单号", example = "RP20261205000003") String replenishNo,
            @Schema(description = "供应商 ID") Long supplierId,
            @Schema(description = "供应商名称") String supplierName,
            @Schema(description = "承诺到货日") LocalDate expectedDate,
            @Schema(description = "首到货时间") LocalDateTime firstArrivedAt,
            @Schema(description = "超期天数", example = "9") Integer lateDays) {
    }

    /** 超期排行。 */
    public record Late(
            @Schema(description = "区间天数", example = "90") Integer days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "超期单，按超期天数倒序") List<LateItem> items) {
    }
}
