package com.yichen.mall.replenish.dto;

import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 补货建议域的响应体（M55 建议与补货单 / M56 到货登记）。
 */
public final class ReplenishViews {

    private ReplenishViews() {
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
            @Schema(description = "是否已配置启用规则", example = "true") Boolean hasRule,
            @Schema(description = "主供应商 ID（M57，空表示未指定）", example = "1") Long supplierId,
            @Schema(description = "主供应商名称，未指定时为空") String supplierName,
            @Schema(description = "供应商已停用（不阻断补货，仅提示）", example = "false") Boolean supplierInactive) {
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
            @Schema(description = "0 待下单 1 已下单 2 已取消 3 部分到货 4 已到货", example = "1") Integer status,
            String statusLabel,
            @Schema(description = "供应商 ID（M57，空表示未指定）", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照（生成当时的名称）") String supplierName,
            @Schema(description = "累计已到件数（M56）", example = "20") Integer arrivedQty,
            @Schema(description = "剩余未到件数 = totalQty - arrivedQty", example = "36") Integer remainQty,
            @Schema(description = "首次全部到齐时间，部分到货时为空") LocalDateTime receivedAt,
            @Schema(description = "生成时使用的销售窗口", example = "30") Integer salesDays,
            String createdBy,
            LocalDateTime createdAt,
            String orderedBy,
            LocalDateTime orderedAt,
            String remark) {

        public static OrderView of(ReplenishOrder order) {
            int total = order.getTotalQty() == null ? 0 : order.getTotalQty();
            int arrived = order.getArrivedQty() == null ? 0 : order.getArrivedQty();
            return new OrderView(order.getId(), order.getReplenishNo(), order.getItemCount(),
                    order.getTotalQty(), order.getStatus(), labelOf(order.getStatus()),
                    order.getSupplierId(), order.getSupplierName(), arrived, Math.max(total - arrived, 0), order.getReceivedAt(),
                    order.getSalesDays(), order.getCreatedBy(), order.getCreatedAt(),
                    order.getOrderedBy(), order.getOrderedAt(), order.getRemark());
        }

        /** 状态中文名（与列表筛选值 0/1/2/3/4 一一对应，对外唯一实现）。 */
        public static String labelOf(Integer status) {
            if (status == null) {
                return "";
            }
            return switch (status) {
                case 0 -> "待下单";
                case 1 -> "已下单";
                case 2 -> "已取消";
                case 3 -> "部分到货";
                case 4 -> "已到货";
                default -> "未知";
            };
        }
    }

    /** 补货单明细（快照 + 到货进度）。 */
    public record OrderItemView(
            @Schema(description = "明细行ID（登记到货时用）", example = "7") Long id,
            Long skuId,
            String skuNo,
            String skuName,
            String spuName,
            Integer availableStock,
            BigDecimal dailySales,
            Integer coverDays,
            Integer safetyStock,
            Integer minOrderQty,
            Integer suggestQty,
            @Schema(description = "该行累计已到件数", example = "20") Integer arrivedQty,
            @Schema(description = "该行剩余可到件数", example = "4") Integer remainQty) {

        public static OrderItemView of(ReplenishOrderItem item) {
            int suggest = item.getSuggestQty() == null ? 0 : item.getSuggestQty();
            int arrived = item.getArrivedQty() == null ? 0 : item.getArrivedQty();
            return new OrderItemView(item.getId(), item.getSkuId(), item.getSkuNo(), item.getSkuName(),
                    item.getSpuName(), item.getAvailableStock(), item.getDailySales(),
                    item.getCoverDays(), item.getSafetyStock(), item.getMinOrderQty(),
                    item.getSuggestQty(), arrived, Math.max(suggest - arrived, 0));
        }
    }

    /** 到货单一行明细。 */
    public record ReceiptItemView(
            @Schema(description = "补货明细行ID", example = "7") Long orderItemId,
            Long skuId,
            String skuNo,
            String skuName,
            @Schema(description = "本次到货件数", example = "10") Integer arrivedQty) {

        public static ReceiptItemView of(ReplenishReceiptItem item) {
            return new ReceiptItemView(item.getOrderItemId(), item.getSkuId(), item.getSkuNo(),
                    item.getSkuName(), item.getArrivedQty());
        }
    }

    /** 到货单（一次登记一行）。 */
    public record ReceiptView(
            Long id,
            @Schema(description = "到货单号", example = "RR20261225000001") String receiptNo,
            Long orderId,
            String replenishNo,
            @Schema(description = "本次到货件数", example = "20") Integer arrivedQty,
            String remark,
            String createdBy,
            LocalDateTime createdAt,
            List<ReceiptItemView> items) {

        public static ReceiptView of(ReplenishReceipt receipt, List<ReplenishReceiptItem> items) {
            return new ReceiptView(receipt.getId(), receipt.getReceiptNo(), receipt.getOrderId(),
                    receipt.getReplenishNo(), receipt.getArrivedQty(), receipt.getRemark(),
                    receipt.getCreatedBy(), receipt.getCreatedAt(),
                    items.stream().map(ReceiptItemView::of).toList());
        }
    }

    /** 补货单详情：单头 + 明细 + 到货记录（最近 20 条，倒序）。 */
    public record OrderDetailView(OrderView order, List<OrderItemView> items, List<ReceiptView> receipts) {
    }

    /** 登记到货的结果：本次到货单 + 登记后的单头（含新状态与到货进度）。 */
    public record ReceiveResult(
            @Schema(description = "到货单ID", example = "3") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261225000003") String receiptNo,
            @Schema(description = "本次到货件数", example = "20") Integer arrivedQty,
            OrderView order,
            List<OrderItemView> items) {
    }

    /** 被跳过的 SKU（已有待下单的补货单 / 不缺货 / 无启用规则）。 */
    public record Skipped(Long skuId, String skuNo, String reason) {
    }

    /** 拆单后的一张补货单（M57）。 */
    public record CreatedOrder(
            @Schema(description = "补货单ID", example = "12") Long orderId,
            @Schema(description = "补货单号", example = "RP20261225000012") String replenishNo,
            @Schema(description = "供应商 ID，空表示未指定供应商", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照，未指定时为空") String supplierName,
            @Schema(description = "该单明细行数", example = "2") Integer itemCount,
            @Schema(description = "该单建议补货总量", example = "36") Integer totalQty) {
    }

    /**
     * 生成补货单的结果（M57 起按供应商自动拆单）。
     *
     * <p><b>兼容旧字段</b>：{@code created}/{@code totalQty} 仍是「明细总行数 / 总件数」；
     * 只生成一张单时顶层回填 {@code orderId}/{@code replenishNo}，多张时为 null 并附 {@code splitHint}，
     * 调用方以 {@code orders[]} 为准。
     */
    public record CreateResult(
            @Schema(description = "补货单ID：仅生成一张时有值，拆成多张时为 null") Long orderId,
            @Schema(description = "补货单号：仅生成一张时有值，拆成多张时为 null") String replenishNo,
            @Schema(description = "实际写入的明细总行数", example = "3") Integer created,
            @Schema(description = "建议补货总量", example = "56") Integer totalQty,
            @Schema(description = "生成的补货单张数", example = "2") Integer orderCount,
            @Schema(description = "拆单提示，只有一张单时为 null", example = "按供应商拆成 2 张补货单") String splitHint,
            @Schema(description = "逐张补货单，按供应商 ID 升序（未指定供应商的在最后）") List<CreatedOrder> orders,
            List<Skipped> skipped) {
    }
}
