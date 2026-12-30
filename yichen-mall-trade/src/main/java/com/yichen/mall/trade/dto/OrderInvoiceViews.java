package com.yichen.mall.trade.dto;

import com.yichen.mall.trade.entity.OrderInvoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 订单开票的响应视图（M78）。
 *
 * <p>{@link #labelOf} 与 {@link #titleTypeLabelOf} / {@link #invoiceTypeLabelOf} 是文案唯一实现，
 * 管理端与 H5 都吃这几个字符串，不在前端各写一份 switch。
 */
public final class OrderInvoiceViews {

    private OrderInvoiceViews() {
    }

    /** 单条申请（买家侧与管理端列表共用）。 */
    public record View(Long id, Long orderId, String orderNo, Integer titleType, String titleTypeLabel,
                       String title, String taxNo, String email, Integer invoiceType, String invoiceTypeLabel,
                       BigDecimal amount, Integer status, String statusLabel, String invoiceNo, String invoiceUrl,
                       LocalDate issuedAt, String issuedBy, String rejectReason, LocalDateTime rejectedAt,
                       String rejectedBy, LocalDateTime canceledAt, String remark, LocalDateTime createdAt) {

        public static View of(OrderInvoice invoice) {
            return new View(invoice.getId(), invoice.getOrderId(), invoice.getOrderNo(), invoice.getTitleType(),
                    titleTypeLabelOf(invoice.getTitleType()), invoice.getTitle(), invoice.getTaxNo(),
                    invoice.getEmail(), invoice.getInvoiceType(), invoiceTypeLabelOf(invoice.getInvoiceType()),
                    invoice.getAmount(), invoice.getStatus(), labelOf(invoice.getStatus()),
                    invoice.getInvoiceNo(), invoice.getInvoiceUrl(), invoice.getIssuedAt(), invoice.getIssuedBy(),
                    invoice.getRejectReason(), invoice.getRejectedAt(), invoice.getRejectedBy(),
                    invoice.getCanceledAt(), invoice.getRemark(), invoice.getCreatedAt());
        }
    }

    /**
     * 管理端详情：申请 + 订单摘要 + 现算可开票额。
     *
     * <p>{@code payable} 是**此刻**的实付净额，与 {@code invoice.amount} 不一致说明订单在申请后发生了退款，
     * 前端据此提示「金额已变，开票会被拒，让买家撤销后重新申请」。
     */
    public record Detail(View invoice, BigDecimal payAmount, BigDecimal refundedAmount, BigDecimal refundedFreight,
                         BigDecimal payable, Integer orderStatus, String orderStatusLabel) {
    }

    /** KPI：待开票全量，其余三项只算区间。 */
    public record Summary(long pendingCount, BigDecimal pendingAmount, long issuedCount, BigDecimal issuedAmount,
                          long rejectedCount) {
    }

    public static String labelOf(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case OrderInvoice.STATUS_PENDING -> "待开票";
            case OrderInvoice.STATUS_ISSUED -> "已开票";
            case OrderInvoice.STATUS_REJECTED -> "已驳回";
            case OrderInvoice.STATUS_CANCELED -> "已撤销";
            default -> "未知状态";
        };
    }

    public static String titleTypeLabelOf(Integer titleType) {
        if (titleType == null) {
            return "";
        }
        return switch (titleType) {
            case OrderInvoice.TITLE_PERSONAL -> "个人";
            case OrderInvoice.TITLE_COMPANY -> "企业";
            default -> "未知";
        };
    }

    public static String invoiceTypeLabelOf(Integer invoiceType) {
        if (invoiceType == null) {
            return "";
        }
        return switch (invoiceType) {
            case OrderInvoice.TYPE_NORMAL -> "电子普通发票";
            case OrderInvoice.TYPE_SPECIAL -> "增值税专用发票";
            default -> "未知";
        };
    }
}
