package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 本月已完成盘点单的盘盈盘亏件数（M62 KPI，`StocktakeItemMapper.monthDiff` 的行类型）。
 */
public record StocktakeMonthDiff(
        @Schema(description = "本月盘盈件数") Long gainQty,
        @Schema(description = "本月盘亏件数") Long lossQty) {
}
