package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 盘点差异归因的原始行（M64）。
 *
 * <p>位置映射：列顺序必须与构造器参数一致；{@code reasonCode} 用 {@code COALESCE(..., '')}
 * 归一，空串即「未归因」（数据库里存的是 NULL）。
 */
public final class StocktakeReasonRows {

    private StocktakeReasonRows() {
    }

    /**
     * 按原因分组的一行：行数与件数。
     *
     * <p>行数别名用 {@code lineCount} 而不是 {@code lines}：{@code LINES} 是 MySQL 关键字，
     * {@code COUNT(*) AS lines} 后面紧跟逗号会直接报 1064（实测 500），换名后正常。
     */
    public record ReasonBucket(
            @Schema(description = "原因编码，空串 = 未归因") String reasonCode,
            @Schema(description = "行数") Long lineCount,
            @Schema(description = "件数（按方向取正）") Long qty) {
    }
}
