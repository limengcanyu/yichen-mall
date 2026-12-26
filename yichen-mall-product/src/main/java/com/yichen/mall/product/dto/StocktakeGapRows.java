package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 盘点点差解释的原始行（M65）。
 *
 * <p>位置映射：列顺序必须与构造器参数一致。两张查询都只读 {@code pms_stock_log}，
 * 不改任何数据（点差是「解释」不是「修正」）。
 */
public final class StocktakeGapRows {

    private StocktakeGapRows() {
    }

    /**
     * 按「SKU × 流水类型」聚合的一行。
     *
     * <p>行数别名用 {@code lineCount} 而不是 {@code lines}/{@code count}：
     * {@code LINES} 是 MySQL 关键字（M64 踩过，{@code AS lines} 直接 1064）。
     * 类型列别名用 {@code logType}，避开 {@code TYPE} 这类易踩词。
     */
    public record GapTypeBucket(
            @Schema(description = "SKU ID") Long skuId,
            @Schema(description = "流水类型 1~9") Integer logType,
            @Schema(description = "笔数") Long lineCount,
            @Schema(description = "可用库存增量合计（有符号）") Long qty,
            @Schema(description = "锁定库存增量合计（有符号，不进恒等式）") Long lockedQty) {
    }

    /**
     * 期间流水明细一行（时间正序由服务层翻）。
     *
     * <p>列顺序固定：id / change_type / change_qty / locked_qty / stock_after /
     * locked_stock_after / order_no / operator / remark / created_at。
     */
    public record GapLogRow(
            @Schema(description = "流水 ID") Long id,
            @Schema(description = "流水类型 1~9") Integer changeType,
            @Schema(description = "可用库存增量（有符号）") Integer changeQty,
            @Schema(description = "锁定库存增量（有符号）") Integer lockedQty,
            @Schema(description = "变更后可用库存，可空") Integer stockAfter,
            @Schema(description = "变更后锁定库存，可空") Integer lockedStockAfter,
            @Schema(description = "关联订单号 / 盘点单号") String orderNo,
            @Schema(description = "操作人") String operator,
            @Schema(description = "备注") String remark,
            @Schema(description = "发生时间") LocalDateTime createdAt) {
    }
}
