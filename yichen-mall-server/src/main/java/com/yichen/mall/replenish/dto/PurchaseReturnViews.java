package com.yichen.mall.replenish.dto;

import com.yichen.mall.replenish.entity.PurchaseReturn;
import com.yichen.mall.replenish.entity.PurchaseReturnItem;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 采购退货（M59）的返回结构。状态文案 {@link #labelOf(Integer)} 是对外唯一实现，
 * 管理端不要另写一套映射。
 */
public final class PurchaseReturnViews {

    private PurchaseReturnViews() {
    }

    /** 退货单列表行（也用于详情头部）。 */
    public record ReturnView(
            @Schema(description = "退货单ID", example = "3") Long id,
            @Schema(description = "退货单号", example = "PT20261225000001") String returnNo,
            @Schema(description = "来源补货单 ID", example = "12") Long orderId,
            @Schema(description = "来源补货单号", example = "RP20261225000012") String replenishNo,
            @Schema(description = "供应商 ID，空表示补货单未指定供应商", example = "1") Long supplierId,
            @Schema(description = "供应商名称快照") String supplierName,
            @Schema(description = "0 待退货 1 已退货 2 已取消", example = "0") Integer status,
            @Schema(description = "状态中文名", example = "待退货") String statusLabel,
            @Schema(description = "退货总件数", example = "10") Integer totalQty,
            @Schema(description = "明细行数", example = "2") Integer itemCount,
            @Schema(description = "退货原因") String reason,
            @Schema(description = "备注") String remark,
            @Schema(description = "建单人") String createdBy,
            @Schema(description = "建单时间") LocalDateTime createdAt,
            @Schema(description = "确认已退时间，未确认时为空") LocalDateTime finishedAt,
            @Schema(description = "确认已退操作人") String finishedBy,
            @Schema(description = "取消时间，未取消时为空") LocalDateTime canceledAt,
            @Schema(description = "取消人") String canceledBy) {

        public static ReturnView of(PurchaseReturn entity, int itemCount) {
            return new ReturnView(entity.getId(), entity.getReturnNo(), entity.getOrderId(),
                    entity.getReplenishNo(), entity.getSupplierId(), entity.getSupplierName(),
                    entity.getStatus(), labelOf(entity.getStatus()), entity.getTotalQty(), itemCount,
                    entity.getReason(), entity.getRemark(), entity.getCreatedBy(), entity.getCreatedAt(),
                    entity.getFinishedAt(), entity.getFinishedBy(),
                    entity.getCanceledAt(), entity.getCanceledBy());
        }
    }

    /** 退货单明细行。 */
    public record ReturnItemView(
            @Schema(description = "明细行ID", example = "5") Long id,
            @Schema(description = "来源到货明细行 ID", example = "31") Long receiptItemId,
            @Schema(description = "来源到货单号", example = "RR20261225000002") String receiptNo,
            @Schema(description = "来源补货明细行 ID", example = "7") Long orderItemId,
            @Schema(description = "SKU ID", example = "1001") Long skuId,
            @Schema(description = "SKU 编码", example = "SP000100-1000") String skuNo,
            @Schema(description = "SKU 名称") String skuName,
            @Schema(description = "该到货行拒收总数快照", example = "3") Integer rejectedQty,
            @Schema(description = "本次退货件数", example = "2") Integer returnQty) {

        public static ReturnItemView of(PurchaseReturnItem item) {
            return new ReturnItemView(item.getId(), item.getReceiptItemId(), item.getReceiptNo(),
                    item.getOrderItemId(), item.getSkuId(), item.getSkuNo(), item.getSkuName(),
                    item.getRejectedQty(), item.getReturnQty());
        }
    }

    /** 退货单详情：头 + 明细。 */
    public record ReturnDetailView(ReturnView order, List<ReturnItemView> items) {
    }

    /** 可退清单的一行（按到货明细行出的拒收集）。 */
    public record ReturnableRow(
            @Schema(description = "到货明细行 ID（建单时用它）", example = "31") Long receiptItemId,
            @Schema(description = "来源到货单 ID", example = "9") Long receiptId,
            @Schema(description = "来源到货单号", example = "RR20261225000002") String receiptNo,
            @Schema(description = "到货登记时间") LocalDateTime receiptCreatedAt,
            @Schema(description = "补货明细行 ID", example = "7") Long orderItemId,
            @Schema(description = "SKU ID", example = "1001") Long skuId,
            @Schema(description = "SKU 编码", example = "SP000100-1000") String skuNo,
            @Schema(description = "SKU 名称") String skuName,
            @Schema(description = "该批拒收件数", example = "3") Integer rejectedQty,
            @Schema(description = "已退件数", example = "1") Integer returnedQty,
            @Schema(description = "剩余可退件数 = 拒收 − 已退", example = "2") Integer returnableQty) {
    }

    /** 建单结果。 */
    public record CreateResult(
            @Schema(description = "退货单ID", example = "3") Long id,
            @Schema(description = "退货单号", example = "PT20261225000001") String returnNo,
            @Schema(description = "退货总件数", example = "10") Integer totalQty,
            @Schema(description = "状态码，建单后恒为 0", example = "0") Integer status,
            @Schema(description = "状态中文名", example = "待退货") String statusLabel) {
    }

    /** 状态中文名（对外唯一实现）。 */
    public static String labelOf(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case PurchaseReturn.STATUS_PENDING -> "待退货";
            case PurchaseReturn.STATUS_FINISHED -> "已退货";
            case PurchaseReturn.STATUS_CANCELED -> "已取消";
            default -> "未知";
        };
    }
}
