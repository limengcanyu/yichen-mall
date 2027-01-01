package com.yichen.mall.refundanalysis.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

/**
 * 售后退款归因的响应体（M87）。
 *
 * <p>纯读视图：库里没有对应的表，全部由 {@code RefundAnalysisService} 从 {@code oms_refund}、
 * {@code oms_refund_item}、{@code oms_refund_reason}、{@code pms_sku/spu/supplier} 现算。
 *
 * <p><b>金额两套口径，不许互相折算</b>（设计 §2.3）：
 * <ul>
 *   <li>{@code refundAmount} = {@code Σ oms_refund.amount}，<b>实退</b>金额，换货恒 0；
 *       原因分布与概览用它。</li>
 *   <li>{@code skuAmount} = {@code Σ CASE WHEN refund_type = 3 THEN 0 ELSE item.amount END}，
 *       <b>按成交单价 × 件数</b>的商品金额；SKU 排行与导出用它。</li>
 *   <li>{@code amountGap = skuAmount − refundAmount}，差额来自优惠/积分在单头与明细之间的分摊、
 *       换货 0 与历史手工单——如实下发、由页面说明，<b>不做分摊也不抹平</b>。</li>
 * </ul>
 */
public final class RefundAnalysisViews {

    private RefundAnalysisViews() {
    }

    /** 概览：六数 + 原因分布（未分类恒排最后）。 */
    public record Summary(
            @Schema(description = "统计起始日（含）", example = "2026-12-03") String from,
            @Schema(description = "统计结束日（含）", example = "2027-01-01") String to,
            @Schema(description = "计入的售后单笔数（0/1/4/5/6/7/8）", example = "12") long refundCount,
            @Schema(description = "件数（含换货）", example = "15") long refundQty,
            @Schema(description = "实退金额（单头口径，换货恒 0）", example = "820.00")
            BigDecimal refundAmount,
            @Schema(description = "商品金额（明细口径，换货 0）", example = "851.00")
            BigDecimal skuAmount,
            @Schema(description = "skuAmount − refundAmount，优惠/积分分摊与换货造成", example = "31.00")
            BigDecimal amountGap,
            @Schema(description = "涉及的 SKU 数", example = "7") long skuCount,
            @Schema(description = "换货件数（refund_type = 3）", example = "3") long exchangeQty,
            @Schema(description = "未分类笔数（原因码为空或字典失效）", example = "2") long unclassifiedCount,
            @Schema(description = "原因分布，按件数降序、未分类最后排") List<Reason> reasons) {
    }

    /** 单个原因分组。{@code ratio} 按<b>件数</b>占全部件数的百分比（scale 1），分母为 0 时 null。 */
    public record Reason(
            @Schema(description = "原因编码；未分类为空串", example = "QUALITY_ISSUE") String code,
            @Schema(description = "原因名称；未分类为「未分类」", example = "质量问题（破损 / 瑕疵）") String name,
            @Schema(description = "件数（含换货）", example = "6") long qty,
            @Schema(description = "实退金额（单头口径）", example = "320.00") BigDecimal amount,
            @Schema(description = "售后单笔数", example = "5") long count,
            @Schema(description = "涉及 SKU 数", example = "3") long skuCount,
            @Schema(description = "件数占比（%），分母为 0 时 null", example = "40.0") BigDecimal ratio) {
    }

    /** SKU 排行：{@code total} 是满足筛选的分组总数，{@code amountTotal} 不受 {@code limit} 影响。 */
    public record SkuRanking(
            @Schema(description = "排行行") List<Sku> rows,
            @Schema(description = "满足筛选的 SKU 分组总数") long total,
            @Schema(description = "是否被 limit 截断") boolean truncated,
            @Schema(description = "全量商品金额合计（= 概览的 skuAmount，不受 keyword/limit 影响）")
            BigDecimal amountTotal) {
    }

    /** SKU 排行行。{@code topReason} 取该 SKU 件数最多的原因（并列取字典 sort_no 小的）。 */
    public record Sku(
            @Schema(description = "SKU ID", example = "12") long skuId,
            @Schema(description = "SKU 编码（可能为空，历史数据）", example = "SP000009-0001") String skuNo,
            @Schema(description = "SKU 名称（现名，取不到时用售后快照）", example = "浅灰 / 均码") String skuName,
            @Schema(description = "商品名（现名）", example = "纯棉短袖 T 恤") String spuName,
            @Schema(description = "主供应商 ID；未指定为 0", example = "3") Long supplierId,
            @Schema(description = "主供应商名称；未指定为空串", example = "杭州锦程纺织") String supplierName,
            @Schema(description = "件数（含换货）", example = "4") long qty,
            @Schema(description = "商品金额（明细口径，换货 0）", example = "156.00") BigDecimal amount,
            @Schema(description = "涉及售后单笔数", example = "3") long count,
            @Schema(description = "最近一次申请时间，yyyy-MM-dd HH:mm", example = "2026-12-28 10:11")
            String lastApplyTime,
            @Schema(description = "最常见原因编码；无原因码时为空串", example = "SIZE_NOT_FIT") String topReason,
            @Schema(description = "最常见原因名称；无原因码时为空串", example = "尺寸 / 规格不合适")
            String topReasonName) {
    }
}
