package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 供应商质量分级（M70）的返回结构。
 *
 * <p>三条口径：
 * <ol>
 *   <li><b>主体是到货明细行</b>：{@code arrivedQty = qualifiedQty + concededQty + rejectedQty}（M58 硬不变量）；</li>
 *   <li><b>三分率之和恒为 100</b>：{@code qualifiedRate + concedeRate + rejectRate = 100}，分母为 0 时三者同为 {@code null}；</li>
 *   <li><b>评级是固定阈值的离散结论</b>：样本不足（到货 &lt; 100 件）时 {@code grade} 为 {@code null}，
 *       不是「B」也不是「C」——「不知道」必须与「合格」「待整改」区分开。</li>
 * </ol>
 *
 * <p>比率全部是<b>百分数</b>（{@code 3.33} 表示 3.33%）。
 */
public final class SupplierQualityViews {

    private SupplierQualityViews() {
    }

    /** 一套质量指标（供应商行、合计行、详情页同一结构）。 */
    public record Metrics(
            @Schema(description = "到货件数（含拒收）", example = "180") Integer arrivedQty,
            @Schema(description = "合格件数", example = "170") Integer qualifiedQty,
            @Schema(description = "让步接收件数（质检判定可用但未达标准，已入库）", example = "6") Integer concededQty,
            @Schema(description = "拒收件数（不入库）", example = "4") Integer rejectedQty,
            @Schema(description = "入库件数 = 合格 + 让步", example = "176") Integer receivedQty,
            @Schema(description = "已退件数（M59 额度占用）", example = "0") Integer returnedQty,
            @Schema(description = "待退件数 = 拒收 − 已退（实时余额）", example = "4") Integer pendingReturnQty,
            @Schema(description = "合格率（百分数，分母为到货件数）", example = "94.44") BigDecimal qualifiedRate,
            @Schema(description = "让步率（百分数）——M69 并入入库率、本版单列", example = "3.33") BigDecimal concedeRate,
            @Schema(description = "拒收率（百分数）", example = "2.22") BigDecimal rejectRate,
            @Schema(description = "入库率（百分数）= 100 − 拒收率（与 M69 的 receiveRate 同口径，便于对照）",
                    example = "97.78") BigDecimal receiveRate,
            @Schema(description = "退货率 = 已退 / 拒收（百分数；无拒收时为 null）", example = "0.00") BigDecimal returnRate,
            @Schema(description = "待退率 = 待退 / 拒收（百分数；无拒收时为 null）", example = "100.00")
                    BigDecimal pendingReturnRate,
            @Schema(description = "入库金额（M61 口径，只累加有价行；全缺价时为 null）", example = "1864.00")
                    BigDecimal receivedAmount,
            @Schema(description = "缺成本价的入库明细行数（这些行没算进金额）", example = "0") Integer missingCostRows) {
    }

    /** 上一等长窗口的对照值（用于环比）。 */
    public record Compare(
            @Schema(description = "上期到货件数；上期无数据时为 null", example = "150") Integer arrivedQty,
            @Schema(description = "上期拒收率（百分数）；上期无数据时为 null", example = "5.33") BigDecimal rejectRate,
            @Schema(description = "上期让步率（百分数）；上期无数据时为 null", example = "2.00") BigDecimal concedeRate,
            @Schema(description = "拒收率变化（本期 − 上期，百分点，scale 2）；任一期为 null 时为 null",
                    example = "-2.11") BigDecimal rejectRateDelta) {
    }

    /** 排行榜一行。{@code grade} 为 A / B / C；样本不足（到货 &lt; 100 件）时为 null。 */
    public record SupplierRow(
            @Schema(description = "供应商 ID，null 表示补货单未指定供应商") Long supplierId,
            @Schema(description = "供应商编码（未指定时为空）", example = "SUP0001") String code,
            @Schema(description = "供应商名称快照；未指定时为「未指定供应商」") String name,
            @Schema(description = "质量评级：A 稳定 / B 观察 / C 待整改；样本不足时为 null",
                    allowableValues = {"A", "B", "C"}, example = "B") String grade,
            @Schema(description = "本期指标") Metrics metrics,
            @Schema(description = "上期对照") Compare prev,
            @Schema(description = "拒收率趋势：1 改善 / 2 恶化 / 0 持平（带宽 0.50 个百分点）/ null 无上期",
                    allowableValues = {"0", "1", "2"}, example = "1") Integer trend,
            @Schema(description = "评级变化：1 升级 / 2 降级 / 0 不变 / null 任一期样本不足",
                    allowableValues = {"0", "1", "2"}, example = "0") Integer gradeChange,
            @Schema(description = "关注：评级为 C，或拒收率趋势恶化") Boolean watch) {
    }

    /** 汇总响应：区间 + 合计 + 排行榜。 */
    public record Summary(
            @Schema(description = "区间天数（30/90/180）", example = "90") Integer days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "区间起始日（含）", example = "2026-09-29") LocalDate start,
            @Schema(description = "区间结束日（含）", example = "2026-12-27") LocalDate end,
            @Schema(description = "全店合计（供应商行累加，比率按合计值重算）") Metrics totals,
            @Schema(description = "供应商行：未指定最后 → C 档优先 → 拒收率 desc → 到货件 desc") List<SupplierRow> suppliers) {
    }

    /** 分月一行（自然月，按到货时间归月）。 */
    public record MonthRow(
            @Schema(description = "月份 yyyy-MM", example = "2026-11") String month,
            @Schema(description = "该月到货件数", example = "60") Integer arrivedQty,
            @Schema(description = "该月合格件数", example = "56") Integer qualifiedQty,
            @Schema(description = "该月让步件数", example = "2") Integer concededQty,
            @Schema(description = "该月拒收件数", example = "2") Integer rejectedQty,
            @Schema(description = "该月拒收率（百分数）", example = "3.33") BigDecimal rejectRate,
            @Schema(description = "该月让步率（百分数）", example = "3.33") BigDecimal concedeRate,
            @Schema(description = "该月已退件数", example = "0") Integer returnedQty) {
    }

    /** 到货明细行（详情清单）。 */
    public record DetailLine(
            @Schema(description = "补货单号", example = "RP20261227000005") String replenishNo,
            @Schema(description = "SKU 编码（到货时快照，可能为空）", example = "SP000100-0001") String skuNo,
            @Schema(description = "SKU 名称（到货时快照）", example = "演示商品 A / 红色") String skuName,
            @Schema(description = "到货时间") LocalDateTime arrivedAt,
            @Schema(description = "到货件数", example = "20") Integer arrivedQty,
            @Schema(description = "合格件数", example = "18") Integer qualifiedQty,
            @Schema(description = "让步件数", example = "0") Integer concededQty,
            @Schema(description = "拒收件数", example = "2") Integer rejectedQty,
            @Schema(description = "已退件数", example = "0") Integer returnedQty,
            @Schema(description = "该行入库金额（缺价时为 null）", example = "144.00") BigDecimal amount) {
    }

    /** 单供应商详情。 */
    public record Detail(
            @Schema(description = "供应商 ID（null = 未指定供应商）") Long supplierId,
            @Schema(description = "供应商编码") String code,
            @Schema(description = "供应商名称") String name,
            @Schema(description = "区间天数", example = "90") Integer days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "质量评级：A / B / C；样本不足为 null", allowableValues = {"A", "B", "C"}, example = "B")
                    String grade,
            @Schema(description = "本期指标") Metrics metrics,
            @Schema(description = "上期对照") Compare prev,
            @Schema(description = "拒收率趋势：1 改善 / 2 恶化 / 0 持平 / null 无上期") Integer trend,
            @Schema(description = "评级变化：1 升级 / 2 降级 / 0 不变 / null 任一期样本不足") Integer gradeChange,
            @Schema(description = "分月序列（按月份升序）") List<MonthRow> months,
            @Schema(description = "到货明细行（拒收件倒序，最多 100 条）") List<DetailLine> rows,
            @Schema(description = "明细是否被截断（超过 100 行时为 true）") Boolean rowsTruncated) {
    }

    /** 质量最差的一行到货。 */
    public record WorstItem(
            @Schema(description = "补货单号", example = "RP20261227000005") String replenishNo,
            @Schema(description = "SKU 编码", example = "SP000100-0001") String skuNo,
            @Schema(description = "SKU 名称", example = "演示商品 A / 红色") String skuName,
            @Schema(description = "供应商 ID（null = 未指定）") Long supplierId,
            @Schema(description = "供应商名称") String supplierName,
            @Schema(description = "到货时间") LocalDateTime arrivedAt,
            @Schema(description = "到货件数", example = "20") Integer arrivedQty,
            @Schema(description = "拒收件数", example = "6") Integer rejectedQty,
            @Schema(description = "该行拒收率（百分数）", example = "30.00") BigDecimal rejectRate) {
    }

    /** 质量最差排行。 */
    public record Worst(
            @Schema(description = "区间天数", example = "90") Integer days,
            @Schema(description = "区间显示名", example = "近 90 天") String label,
            @Schema(description = "拒收件数最多的到货行，按拒收件数倒序、到货时间升序") List<WorstItem> items) {
    }
}
