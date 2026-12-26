package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 一页盘点单的差异汇总（M62，`StocktakeItemMapper.summarize` 的行类型）。
 *
 * <p>列顺序与 SQL 一致（record 走位置映射，不认 {@code AS} 别名）。
 */
public record StocktakeCounts(
        @Schema(description = "盘点单 ID") Long stocktakeId,
        @Schema(description = "已填实盘行数") Integer countedCount,
        @Schema(description = "有差异行数") Integer diffCount,
        @Schema(description = "盘盈件数合计") Integer gainQty,
        @Schema(description = "盘亏件数合计") Integer lossQty) {
}
