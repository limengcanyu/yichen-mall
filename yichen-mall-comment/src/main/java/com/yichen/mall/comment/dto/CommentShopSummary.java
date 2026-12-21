package com.yichen.mall.comment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 店铺级评价汇总（M27）。
 *
 * <p>口径见 {@code docs/设计_M27-评价运营闭环.md} §3：均分、好评率、星级分布、待回复都只算
 * <b>显示中</b>评价；总数、有图数、近 7 天新增含隐藏；全部现算聚合，不落冗余计数列。
 */
@Schema(description = "店铺级评价汇总")
public record CommentShopSummary(
        @Schema(description = "评价总数（含已隐藏）", example = "128") long total,
        @Schema(description = "显示中评价数", example = "121") long visible,
        @Schema(description = "已隐藏评价数", example = "7") long hidden,
        @Schema(description = "已回复数（只算显示中）", example = "96") long replied,
        @Schema(description = "待回复数（显示中且回复为空）", example = "25") long pendingReply,
        @Schema(description = "有图评价数（含隐藏）", example = "38") long withImage,
        @Schema(description = "均分（只算显示中，1 位小数，无评价为 0）", example = "4.6")
        BigDecimal avgScore,
        @Schema(description = "好评率（%）：显示中 score>=4 占比，1 位小数", example = "91.7")
        BigDecimal positiveRate,
        @Schema(description = "星级分布（只算显示中），star1~star5 恒存在", example = "{\"star5\":74}")
        Map<String, Long> dist,
        @Schema(description = "近 7 天新增评价数（含隐藏，按 created_at 自然日）", example = "12")
        long last7Days) {
}
