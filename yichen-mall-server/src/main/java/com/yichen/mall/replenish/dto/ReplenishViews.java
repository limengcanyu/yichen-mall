package com.yichen.mall.replenish.dto;

import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishReceipt;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import com.yichen.mall.replenish.service.PurchaseAmounts;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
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
            @Schema(description = "到货是否需质检（M58）：1 需检 0 免检", example = "0") Integer inspectRequired,
            String remark,
            LocalDateTime updatedAt) {

        public static RuleView of(ReplenishRule rule, String skuNo, String skuName, String spuName,
                                  Integer availableStock, BigDecimal dailySales) {
            return new RuleView(rule.getId(), rule.getSkuId(), skuNo, skuName, spuName,
                    availableStock, dailySales, rule.getSafetyStock(), rule.getCoverDays(),
                    rule.getMinOrderQty(), rule.getEnabled(), rule.getInspectRequired(),
                    rule.getRemark(), rule.getUpdatedAt());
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
            @Schema(description = "供应商已停用（不阻断补货，仅提示）", example = "false") Boolean supplierInactive,
            @Schema(description = "该 SKU 到货是否需质检（M58）：1 需检 0 免检", example = "0") Integer inspectRequired,
            @Schema(description = "采购成本价（M61，空 = 未维护）", example = "88.50") BigDecimal costPrice,
            @Schema(description = "建议金额 = 建议量 × 成本价；成本价为空时为 null", example = "2124.00") BigDecimal amount) {
    }

    /** 预览整体：汇总 + 行。 */
    public record PreviewView(
            @Schema(description = "建议补货 SKU 数", example = "3") Integer suggestCount,
            @Schema(description = "建议补货总量", example = "56") Integer suggestQty,
            @Schema(description = "未配置启用规则且可售低于阈值的 SKU 数", example = "2") Integer noRuleLowCount,
            @Schema(description = "本次使用的销售窗口天数", example = "30") Integer salesDays,
            List<PreviewRow> rows,
            @Schema(description = "建议采购金额合计（全部行都有成本价时才非空）", example = "5600.00") BigDecimal totalAmount,
            @Schema(description = "未维护成本价的 SKU 数（金额算不全的原因）", example = "1") Integer missingCostCount) {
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
            @Schema(description = "累计已到件数（M56，含拒收）", example = "20") Integer arrivedQty,
            @Schema(description = "累计入库件数（M58，= 合格 + 让步）", example = "18") Integer receivedQty,
            @Schema(description = "累计拒收件数（M58，不入库）", example = "2") Integer rejectedQty,
            @Schema(description = "剩余未到件数 = totalQty - arrivedQty", example = "36") Integer remainQty,
            @Schema(description = "首次全部到齐时间，部分到货时为空") LocalDateTime receivedAt,
            @Schema(description = "生成时使用的销售窗口", example = "30") Integer salesDays,
            String createdBy,
            LocalDateTime createdAt,
            String orderedBy,
            LocalDateTime orderedAt,
            @Schema(description = "M69 承诺到货日（空=未约定交期，不参与准时率）", example = "2027-01-10")
            LocalDate expectedDate,
            String remark,
            @Schema(description = "建议采购金额快照（M61，有明细缺成本价时为 null）", example = "5600.00") BigDecimal totalAmount,
            @Schema(description = "缺成本价的明细行数（按明细现算，不落列）", example = "0") Integer missingCostCount) {

        public static OrderView of(ReplenishOrder order) {
            return of(order, 0);
        }

        /** @param missingCostCount 该单未维护成本价的明细行数（调用方现算后传入） */
        public static OrderView of(ReplenishOrder order, int missingCostCount) {
            int total = order.getTotalQty() == null ? 0 : order.getTotalQty();
            int arrived = order.getArrivedQty() == null ? 0 : order.getArrivedQty();
            return new OrderView(order.getId(), order.getReplenishNo(), order.getItemCount(),
                    order.getTotalQty(), order.getStatus(), labelOf(order.getStatus()),
                    order.getSupplierId(), order.getSupplierName(), arrived,
                    order.getReceivedQty(), order.getRejectedQty(), Math.max(total - arrived, 0), order.getReceivedAt(),
                    order.getSalesDays(), order.getCreatedBy(), order.getCreatedAt(),
                    order.getOrderedBy(), order.getOrderedAt(), order.getExpectedDate(), order.getRemark(),
                    order.getTotalAmount(), missingCostCount);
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
            @Schema(description = "该行累计已到件数（含拒收）", example = "20") Integer arrivedQty,
            @Schema(description = "该行累计入库件数（M58）", example = "18") Integer receivedQty,
            @Schema(description = "该行累计拒收件数（M58）", example = "2") Integer rejectedQty,
            @Schema(description = "该行剩余可到件数", example = "4") Integer remainQty,
            @Schema(description = "该 SKU 到货是否需质检（M58）：1 需检 0 免检", example = "0") Integer inspectRequired,
            @Schema(description = "生成时快照的采购成本价（M61，空 = 当时未维护）", example = "88.50") BigDecimal costPrice,
            @Schema(description = "建议金额 = 建议量 × 快照成本价；缺价时为 null", example = "2124.00") BigDecimal amount) {

        public static OrderItemView of(ReplenishOrderItem item) {
            return of(item, null);
        }

        /** @param inspectRequired 该 SKU 规则的质检开关，null 视为免检 */
        public static OrderItemView of(ReplenishOrderItem item, Integer inspectRequired) {
            int suggest = item.getSuggestQty() == null ? 0 : item.getSuggestQty();
            int arrived = item.getArrivedQty() == null ? 0 : item.getArrivedQty();
            return new OrderItemView(item.getId(), item.getSkuId(), item.getSkuNo(), item.getSkuName(),
                    item.getSpuName(), item.getAvailableStock(), item.getDailySales(),
                    item.getCoverDays(), item.getSafetyStock(), item.getMinOrderQty(),
                    item.getSuggestQty(), arrived, item.getReceivedQty(), item.getRejectedQty(),
                    Math.max(suggest - arrived, 0),
                    Integer.valueOf(1).equals(inspectRequired) ? 1 : 0,
                    item.getCostPrice(),
                    PurchaseAmounts.amountOf(item.getSuggestQty(), item.getCostPrice()));
        }
    }

    /** 到货单一行明细（M58 起带检验三数与结论）。 */
    public record ReceiptItemView(
            @Schema(description = "补货明细行ID", example = "7") Long orderItemId,
            Long skuId,
            String skuNo,
            String skuName,
            @Schema(description = "本次到货件数（实到，含拒收）", example = "10") Integer arrivedQty,
            @Schema(description = "本次合格件数", example = "8") Integer qualifiedQty,
            @Schema(description = "本次让步接收件数", example = "1") Integer concededQty,
            @Schema(description = "本次拒收件数（不入库）", example = "1") Integer rejectedQty,
            @Schema(description = "检验结论：1 全合格 2 含让步 3 部分拒收 4 全拒收", example = "3") Integer conclusion,
            @Schema(description = "检验结论中文名", example = "部分拒收") String conclusionLabel,
            @Schema(description = "该到货行累计已退件数（M59）", example = "1") Integer returnedQty,
            @Schema(description = "该到货行剩余可退件数 = 拒收 − 已退（M59）", example = "1") Integer returnableQty,
            @Schema(description = "采购成本价（M61，取补货明细上的生成时快照）", example = "88.50") BigDecimal unitPrice,
            @Schema(description = "本次入库金额 =（合格 + 让步）× 成本价；缺价时为 null", example = "792.00")
            BigDecimal receivedAmount,
            @Schema(description = "本次拒收金额 = 拒收 × 成本价（损失参考，不进应付）；缺价时为 null", example = "88.50")
            BigDecimal rejectedAmount) {

        public static ReceiptItemView of(ReplenishReceiptItem item) {
            return of(item, null);
        }

        /**
         * @param unitPrice 该行在补货明细上的成本价快照（M61）；调用方未提供时为 null（金额一律为空）
         */
        public static ReceiptItemView of(ReplenishReceiptItem item, BigDecimal unitPrice) {
            int qualified = item.getQualifiedQty() == null ? 0 : item.getQualifiedQty();
            int conceded = item.getConcededQty() == null ? 0 : item.getConcededQty();
            int rejected = item.getRejectedQty() == null ? 0 : item.getRejectedQty();
            int returned = item.getReturnedQty() == null ? 0 : item.getReturnedQty();
            Integer conclusion = conclusionOf(qualified, conceded, rejected);
            return new ReceiptItemView(item.getOrderItemId(), item.getSkuId(), item.getSkuNo(),
                    item.getSkuName(), item.getArrivedQty(), qualified, conceded, rejected,
                    conclusion, conclusionLabelOf(conclusion),
                    returned, Math.max(rejected - returned, 0),
                    unitPrice, PurchaseAmounts.amountOf(qualified + conceded, unitPrice),
                    PurchaseAmounts.amountOf(rejected, unitPrice));
        }

        /** 检验结论：拒收占满 → 4；有拒收 → 3；有让步 → 2；否则 1（现算，不落列）。 */
        public static int conclusionOf(int qualified, int conceded, int rejected) {
            if (rejected > 0) {
                return qualified + conceded == 0 ? 4 : 3;
            }
            return conceded > 0 ? 2 : 1;
        }

        /** 结论中文名（对外唯一实现）。 */
        public static String conclusionLabelOf(Integer conclusion) {
            if (conclusion == null) {
                return "";
            }
            return switch (conclusion) {
                case 1 -> "全合格";
                case 2 -> "含让步";
                case 3 -> "部分拒收";
                case 4 -> "全拒收";
                default -> "未知";
            };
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
            List<ReceiptItemView> items,
            @Schema(description = "本次入库金额合计（M61，全部行有价时才非空）", example = "792.00") BigDecimal receivedAmount) {

        public static ReceiptView of(ReplenishReceipt receipt, List<ReplenishReceiptItem> items) {
            return of(receipt, items, java.util.Map.of());
        }

        /** @param unitPrices 补货明细行 ID → 成本价快照（M61），缺失即金额为空 */
        public static ReceiptView of(ReplenishReceipt receipt, List<ReplenishReceiptItem> items,
                                    java.util.Map<Long, BigDecimal> unitPrices) {
            List<ReceiptItemView> rows = items.stream()
                    .map(item -> ReceiptItemView.of(item, unitPrices.get(item.getOrderItemId())))
                    .toList();
            BigDecimal receivedAmount = PurchaseAmounts.totalOf(
                    rows.stream().map(ReceiptItemView::receivedAmount).toList());
            return new ReceiptView(receipt.getId(), receipt.getReceiptNo(), receipt.getOrderId(),
                    receipt.getReplenishNo(), receipt.getArrivedQty(), receipt.getRemark(),
                    receipt.getCreatedBy(), receipt.getCreatedAt(), rows, receivedAmount);
        }
    }

    /** 补货单详情：单头 + 明细 + 到货记录（最近 20 条，倒序）。 */
    public record OrderDetailView(OrderView order, List<OrderItemView> items, List<ReceiptView> receipts) {
    }

    /** 登记到货的结果：本次到货单 + 登记后的单头（含新状态与到货进度）。 */
    public record ReceiveResult(
            @Schema(description = "到货单ID", example = "3") Long receiptId,
            @Schema(description = "到货单号", example = "RR20261225000003") String receiptNo,
            @Schema(description = "本次到货件数（实到，含拒收）", example = "20") Integer arrivedQty,
            @Schema(description = "本次入库件数（M58，= 合格 + 让步）", example = "18") Integer receivedQty,
            @Schema(description = "本次拒收件数（M58，不入库）", example = "2") Integer rejectedQty,
            OrderView order,
            List<OrderItemView> items,
            @Schema(description = "本次入库金额合计（M61，全部行有价时才非空）", example = "792.00") BigDecimal receivedAmount) {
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
