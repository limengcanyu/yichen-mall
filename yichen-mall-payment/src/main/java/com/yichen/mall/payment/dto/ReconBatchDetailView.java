package com.yichen.mall.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 对账批次详情（M54）：批次汇总 + 按类型的差异分布。
 *
 * <p>{@code byType} 固定按类型升序（1 渠道独有 / 2 库内独有 / 3 金额不符），
 * 没有差异的类型不出现；前端据 {@code total} / {@code pending} 渲染分型胶囊。
 */
@Schema(description = "对账批次详情：批次汇总与按类型统计的差异分布")
public record ReconBatchDetailView(
        @Schema(description = "批次汇总") ReconBatchView batch,
        @Schema(description = "按类型统计的差异分布") List<TypeCount> byType,
        @Schema(description = "待处理差异笔数", example = "2") Long pendingCount,
        @Schema(description = "差异总笔数", example = "3") Long totalCount) {

    /**
     * 某类型的笔数。
     *
     * @param diffType      1 渠道独有 2 库内独有 3 金额不符
     * @param diffTypeLabel 类型名称
     * @param total         该类型总笔数
     * @param pending       该类型待处理笔数
     */
    @Schema(description = "按类型统计的差异笔数")
    public record TypeCount(
            @Schema(description = "差异类型", example = "1") Integer diffType,
            @Schema(description = "类型名称", example = "渠道独有") String diffTypeLabel,
            @Schema(description = "该类型总笔数", example = "1") Long total,
            @Schema(description = "该类型待处理笔数", example = "1") Long pending) {
    }
}
