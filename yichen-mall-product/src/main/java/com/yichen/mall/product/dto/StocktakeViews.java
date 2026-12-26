package com.yichen.mall.product.dto;

import com.yichen.mall.product.entity.Stocktake;
import com.yichen.mall.product.entity.StocktakeItem;
import com.yichen.mall.product.entity.StocktakeReason;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 库存盘点单的响应体（M62）。
 *
 * <p>差异、盘盈、盘亏全部由服务层按明细现算后填进视图，
 * 数据库里没有对应的列（见 {@code V43__stocktake.sql} 的口径说明）。
 */
public final class StocktakeViews {

    private StocktakeViews() {
    }

    /** 状态文案：唯一的显示名来源。 */
    public static String labelOf(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case Stocktake.STATUS_COUNTING -> "盘点中";
            case Stocktake.STATUS_PENDING -> "待审核";
            case Stocktake.STATUS_FINISHED -> "已完成";
            case Stocktake.STATUS_CANCELED -> "已取消";
            default -> "未知";
        };
    }

    /** 范围文案。 */
    public static String scopeLabelOf(Integer scope) {
        if (scope == null) {
            return "未知";
        }
        return switch (scope) {
            case Stocktake.SCOPE_ALL -> "全量";
            case Stocktake.SCOPE_CATEGORY -> "按分类";
            case Stocktake.SCOPE_SKU -> "手工选";
            default -> "未知";
        };
    }

    /** 列表一行。 */
    public record ListRow(
            @Schema(description = "盘点单 ID", example = "1") Long id,
            @Schema(description = "盘点单号", example = "PC20261226000001") String stocktakeNo,
            @Schema(description = "盘点名称") String name,
            @Schema(description = "范围：1 全量 2 按分类 3 手工选", example = "1") Integer scope,
            @Schema(description = "范围文案", example = "全量") String scopeLabel,
            @Schema(description = "范围摘要") String scopeRef,
            @Schema(description = "1 盘点中 2 待审核 3 已完成 4 已取消", example = "1") Integer status,
            @Schema(description = "状态文案", example = "盘点中") String statusLabel,
            @Schema(description = "明细行数", example = "25") Integer itemCount,
            @Schema(description = "已填实盘行数", example = "25") Integer countedCount,
            @Schema(description = "有差异行数", example = "3") Integer diffCount,
            @Schema(description = "盘盈件数合计", example = "12") Integer gainQty,
            @Schema(description = "盘亏件数合计", example = "5") Integer lossQty,
            String createdBy,
            LocalDateTime startedAt,
            LocalDateTime submittedAt,
            LocalDateTime finishedAt,
            LocalDateTime canceledAt,
            String remark) {
    }

    /** 明细一行：账面快照 + 实盘 + 差异（现算）+ 当前库存（实时读，供人自查时点差）。 */
    public record ItemView(
            @Schema(description = "明细行 ID", example = "12") Long id,
            @Schema(description = "SKU ID", example = "1000") Long skuId,
            @Schema(description = "SKU 编码（快照）", example = "SP000100-1000") String skuNo,
            @Schema(description = "SKU 名称（快照）") String skuName,
            @Schema(description = "商品名称（快照）") String spuName,
            @Schema(description = "账面快照（生成时的 stock）", example = "18") Integer bookQty,
            @Schema(description = "实盘件数，null = 未盘", example = "15") Integer countedQty,
            @Schema(description = "差异 = 实盘 − 账面，未盘为 null", example = "-3") Integer diffQty,
            @Schema(description = "当前可用库存（实时，不等于账面快照）", example = "16") Integer currentStock,
            @Schema(description = "差异原因（自由备注）") String reason,
            @Schema(description = "差异原因编码（M64 归类键，null = 未归因）", example = "LOST") String reasonCode) {

        public static ItemView of(StocktakeItem item, Integer currentStock) {
            int book = item.getBookQty() == null ? 0 : item.getBookQty();
            Integer counted = item.getCountedQty();
            return new ItemView(item.getId(), item.getSkuId(), item.getSkuNo(), item.getSkuName(),
                    item.getSpuName(), book, counted, counted == null ? null : counted - book,
                    currentStock, item.getReason(), item.getReasonCode());
        }
    }

    /** 详情：单头 + 汇总 + 明细。 */
    public record Detail(
            @Schema(description = "盘点单 ID") Long id,
            @Schema(description = "盘点单号") String stocktakeNo,
            @Schema(description = "盘点名称") String name,
            @Schema(description = "范围") Integer scope,
            @Schema(description = "范围文案") String scopeLabel,
            @Schema(description = "范围摘要") String scopeRef,
            @Schema(description = "状态") Integer status,
            @Schema(description = "状态文案") String statusLabel,
            @Schema(description = "明细行数") Integer itemCount,
            @Schema(description = "已填实盘行数") Integer countedCount,
            @Schema(description = "有差异行数") Integer diffCount,
            @Schema(description = "盘盈件数合计") Integer gainQty,
            @Schema(description = "盘亏件数合计") Integer lossQty,
            String createdBy,
            String submittedBy,
            String canceledBy,
            LocalDateTime startedAt,
            LocalDateTime submittedAt,
            LocalDateTime finishedAt,
            LocalDateTime canceledAt,
            String remark,
            @Schema(description = "明细；未盘行 countedQty/diffQty 为 null") List<ItemView> items) {
    }

    /** 列表 KPI。 */
    public record Summary(
            @Schema(description = "盘点中张数", example = "2") long counting,
            @Schema(description = "待审核张数", example = "1") long pending,
            @Schema(description = "本月已完成张数", example = "3") long finishedThisMonth,
            @Schema(description = "本月盘盈件数", example = "12") long monthGainQty,
            @Schema(description = "本月盘亏件数", example = "5") long monthLossQty) {
    }

    /** 建单结果。 */
    public record CreateResult(
            @Schema(description = "盘点单 ID", example = "1") Long id,
            @Schema(description = "盘点单号", example = "PC20261226000001") String stocktakeNo,
            @Schema(description = "生成的明细行数", example = "25") Integer itemCount,
            @Schema(description = "状态：1 盘点中", example = "1") Integer status,
            @Schema(description = "状态文案", example = "盘点中") String statusLabel) {
    }

    // ---------------------------------------------------------------- M64 差异归因

    /** 方向文案（1 盘盈 / 2 盘亏 / 3 通用）：字典「适用」列与汇总共用的唯一显示名来源。 */
    public static String directionLabelOf(Integer direction) {
        if (direction == null) {
            return "通用";
        }
        return switch (direction) {
            case 1 -> "盘盈";
            case 2 -> "盘亏";
            case 3 -> "通用";
            default -> "通用";
        };
    }

    /** 原因字典一行：只存 code，{@code name} 是当前值（改名即时生效）。 */
    public record ReasonView(
            @Schema(description = "字典 ID", example = "1") Long id,
            @Schema(description = "原因编码", example = "LOST") String code,
            @Schema(description = "原因名称", example = "丢失/短少") String name,
            @Schema(description = "适用方向：1 盘盈 2 盘亏 3 两者", example = "2") Integer direction,
            @Schema(description = "适用方向文案", example = "盘亏") String directionLabel,
            @Schema(description = "排序", example = "20") Integer sortNo,
            @Schema(description = "1 启用 0 停用", example = "1") Integer enabled,
            @Schema(description = "备注") String remark,
            LocalDateTime updatedAt) {

        public static ReasonView of(StocktakeReason reason) {
            return new ReasonView(reason.getId(), reason.getCode(), reason.getName(),
                    reason.getDirection(), directionLabelOf(reason.getDirection()),
                    reason.getSortNo(), reason.getEnabled(), reason.getRemark(), reason.getUpdatedAt());
        }
    }

    /** 归因汇总的一行。 */
    public record ReasonSummaryRow(
            @Schema(description = "原因编码", example = "LOST") String reasonCode,
            @Schema(description = "原因名称（字典当前值，缺失回退编码）", example = "丢失/短少") String reasonName,
            @Schema(description = "行数", example = "2") long lines,
            @Schema(description = "件数（按方向取正）", example = "8") long qty) {
    }

    /** 未归因合计（恒排在明细最后）。 */
    public record Unclassified(
            @Schema(description = "未归因行数", example = "1") long lines,
            @Schema(description = "未归因件数", example = "3") long qty) {
    }

    /** 归因汇总：与 M63 趋势同一时间口径，{@code totalQty} 恒等于该方向 trend 的合计。 */
    public record ReasonSummaryView(
            @Schema(description = "统计月数：3 / 6 / 12", example = "6") int months,
            @Schema(description = "方向：loss 盘亏 / gain 盘盈", example = "loss") String direction,
            @Schema(description = "区间起（含）", example = "2026-07-01") String from,
            @Schema(description = "区间止（不含）", example = "2027-01-01") String to,
            @Schema(description = "行数合计（含未归因）", example = "5") long totalLines,
            @Schema(description = "件数合计（含未归因）", example = "11") long totalQty,
            @Schema(description = "按原因分组的明细，按件数倒序") List<ReasonSummaryRow> rows,
            @Schema(description = "未归因合计") Unclassified unclassified) {
    }
}
