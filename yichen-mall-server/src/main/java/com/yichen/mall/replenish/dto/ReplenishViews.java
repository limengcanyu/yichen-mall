package com.yichen.mall.replenish.dto;

import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 补货建议域的响应体（M55）。
 */
public final class ReplenishViews {

    private ReplenishViews() {
    }

    private static String statusLabel(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case 0 -> "待下单";
            case 1 -> "已下单";
            case 2 -> "已取消";
            default -> "未知";
        };
    }

    /** 规则列表一行：规则 + SKU 信息 + 日均销量。 */
    public record RuleView(
            @Schema(description = "规则ID", example = "1") Long id,
            @Schema(description = "SKU ID", example = "1010") Long skuId,
            @Schema(description = "SKU 编码", example = "SP000111-0010") String skuNo,
            @Schema(description = "SKU 名称") String skuName,
            @Schema(description = "商品名称") String spuName,
            @Schema(description = "可售 = stock - locked_stock", example = "8") Integer availableStock,
            @Schema(description = "近 30 天日均销量", example = "1.20") BigDecimal dailySales,
            @Schema(description = "安全库存", example = "5") Integer safetyStock,
            @Schema(description = "覆盖天数", example = "15") Integer coverDays,
            @Schema(description = "起订量", example = "1") Integer minOrderQty,
            @Schema(description = "1 启用 0 停用", example = "1") Integer enabled,
            String remark,
            LocalDateTime updatedAt) {

        public static RuleView of(ReplenishRule rule, String skuNo, String skuName, String spuName,
                                  Integer availableStock, BigDecimal dailySales) {
            return new RuleView(rule.getId(), rule.getSkuId(), skuNo, skuName, spuName,
                    availableStock, dailySales, rule.getSafetyStock(), rule.getCoverDays(),
                    rule.getMinOrderQty(), rule.getEnabled(), rule.getRemark(), rule.getUpdatedAt());
        }
    }

    /** 预览一行（不落库）。 */
    public record PreviewRow(
            @Schema(description = "SKU ID", example = "1010") Long skuId,
            @Schema(description = "SKU 编码") String skuNo,
            String skuName,
            String spuName,
            @Schema(description = "可售", example = "8") Integer availableStock,
            @Schema(description = "日均销量", example = "1.20") BigDecimal dailySales,
            @Schema(description = "覆盖天数（请求覆盖值优先）", example = "15") Integer coverDays,
            Integer safetyStock,
            Integer minOrderQty,
            @Schema(description = "建议补货量（已按起订量取整），0 表示不缺货", example = "24") Integer suggestQty,
            @Schema(description = "是否已配置启用规则", example = "true") Boolean hasRule) {
    }

    /** 预览整体：汇总 + 行。 */
    public record PreviewView(
            @Schema(description = "建议补货 SKU 数", example = "3") Integer suggestCount,
            @Schema(description = "建议补货总量", example = "56") Integer suggestQty,
            @Schema(description = "未配置启用规则且可售低于阈值的 SKU 数", example = "2") Integer noRuleLowCount,
            @Schema(description = "本次使用的销售窗口天数", example = "30") Integer salesDays,
            List<PreviewRow> rows) {
    }

    /** 补货单列表一行。 */
    public record OrderView(
            Long id,
            @Schema(description = "补货单号", example = "RP20261225000001") String replenishNo,
            @Schema(description = "明细行数", example = "3") Integer itemCount,
            @Schema(description = "建议补货总量", example = "56") Integer totalQty,
            @Schema(description = "0 待下单 1 已下单 2 已取消", example = "0") Integer status,
            String statusLabel,
            @Schema(description = "生成时使用的销售窗口", example = "30") Integer salesDays,
            String createdBy,
            LocalDateTime createdAt,
            String orderedBy,
            LocalDateTime orderedAt,
            String remark) {

        public static OrderView of(ReplenishOrder order) {
            return new OrderView(order.getId(), order.getReplenishNo(), order.getItemCount(),
                    order.getTotalQty(), order.getStatus(), labelOf(order.getStatus()),
                    order.getSalesDays(), order.getCreatedBy(), order.getCreatedAt(),
                    order.getOrderedBy(), order.getOrderedAt(), order.getRemark());
        }

        /** 状态中文名（与列表筛选值 0/1/2 一一对应）。 */
        private static String labelOf(Integer status) {
            if (status == null) {
                return "";
            }
            return switch (status) {
                case 0 -> "待下单";
                case 1 -> "已下单";
                case 2 -> "已取消";
                default -> "未知";
            };
        }
    }

    /** 补货单明细（快照）。 */
    public record OrderItemView(
            Long skuId,
            String skuNo,
            String skuName,
            String spuName,
            Integer availableStock,
            BigDecimal dailySales,
            Integer coverDays,
            Integer safetyStock,
            Integer minOrderQty,
            Integer suggestQty) {

        public static OrderItemView of(ReplenishOrderItem item) {
            return new OrderItemView(item.getSkuId(), item.getSkuNo(), item.getSkuName(),
                    item.getSpuName(), item.getAvailableStock(), item.getDailySales(),
                    item.getCoverDays(), item.getSafetyStock(), item.getMinOrderQty(),
                    item.getSuggestQty());
        }
    }

    /** 补货单详情。 */
    public record OrderDetailView(OrderView order, List<OrderItemView> items) {
    }

    /** 被跳过的 SKU（已有待下单的补货单 / 不缺货 / 无启用规则）。 */
    public record Skipped(Long skuId, String skuNo, String reason) {
    }

    /** 生成补货单的结果。 */
    public record CreateResult(
            @Schema(description = "补货单ID，全部被跳过时为 null") Long orderId,
            @Schema(description = "补货单号，全部被跳过时为 null") String replenishNo,
            @Schema(description = "实际写入的明细行数", example = "3") Integer created,
            @Schema(description = "建议补货总量", example = "56") Integer totalQty,
            List<Skipped> skipped) {
    }
}
