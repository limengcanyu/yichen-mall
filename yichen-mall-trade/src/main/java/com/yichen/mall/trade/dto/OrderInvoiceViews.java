package com.yichen.mall.trade.dto;

import com.yichen.mall.trade.entity.OrderInvoice;
import com.yichen.mall.trade.entity.OrderInvoiceRed;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单开票的响应视图（M78 / M81）。
 *
 * <p>{@link #labelOf} 与 {@link #titleTypeLabelOf} / {@link #invoiceTypeLabelOf} 是文案唯一实现，
 * 管理端与 H5 都吃这几个字符串，不在前端各写一份 switch。
 *
 * <p>M81 起每条申请都带一组<b>红冲派生值</b>：
 * {@code refundedTotal}（订单退款合计：商品 + 运费）、{@code redAmount}（已红冲累计）、
 * {@code redRemain}（剩余可红冲）、{@code redStatus}（1 无需 / 2 待红冲 / 3 已红冲）。
 * 算式只有 {@link #redCapOf} 与 {@link #redStatusOf} 两份；SQL 侧
 * {@code OrderInvoiceQueryMapper.countPendingRed} 是镜像，改一边必须改另一边。
 */
public final class OrderInvoiceViews {

    /** 无需红冲（未开票或未发生退款） */
    public static final int RED_NONE = 1;
    /** 待红冲（还有可冲余额） */
    public static final int RED_PENDING = 2;
    /** 已红冲（可冲余额为 0 且冲过） */
    public static final int RED_DONE = 3;

    private static final int AMOUNT_SCALE = 2;
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private OrderInvoiceViews() {
    }

    /**
     * 单条申请（买家侧与管理端列表共用）。
     *
     * <p>已开票的行必须用三参 {@link #of(OrderInvoice, BigDecimal, BigDecimal)} 装配真实退款与红冲额；
     * 单参重载只用于「待开票 / 已驳回 / 已撤销」这类与红冲无关的场景（红冲状态恒为「无需红冲」）。
     */
    public record View(Long id, Long orderId, String orderNo, Integer titleType, String titleTypeLabel,
                       String title, String taxNo, String email, Integer invoiceType, String invoiceTypeLabel,
                       BigDecimal amount, Integer status, String statusLabel, String invoiceNo, String invoiceUrl,
                       LocalDate issuedAt, String issuedBy, String rejectReason, LocalDateTime rejectedAt,
                       String rejectedBy, LocalDateTime canceledAt, String remark, LocalDateTime createdAt,
                       BigDecimal refundedTotal, BigDecimal redAmount, BigDecimal redRemain,
                       Integer redStatus, String redStatusLabel) {

        public static View of(OrderInvoice invoice) {
            return of(invoice, null, null);
        }

        public static View of(OrderInvoice invoice, BigDecimal refundedTotal, BigDecimal redAmount) {
            BigDecimal refunded = money(refundedTotal);
            BigDecimal red = money(redAmount);
            int redStatus = redStatusOf(invoice.getStatus(), invoice.getAmount(), refunded, red);
            return new View(invoice.getId(), invoice.getOrderId(), invoice.getOrderNo(), invoice.getTitleType(),
                    titleTypeLabelOf(invoice.getTitleType()), invoice.getTitle(), invoice.getTaxNo(),
                    invoice.getEmail(), invoice.getInvoiceType(), invoiceTypeLabelOf(invoice.getInvoiceType()),
                    invoice.getAmount(), invoice.getStatus(), labelOf(invoice.getStatus()),
                    invoice.getInvoiceNo(), invoice.getInvoiceUrl(), invoice.getIssuedAt(), invoice.getIssuedBy(),
                    invoice.getRejectReason(), invoice.getRejectedAt(), invoice.getRejectedBy(),
                    invoice.getCanceledAt(), invoice.getRemark(), invoice.getCreatedAt(),
                    refunded, red, redCapOf(invoice.getAmount(), refunded, red), redStatus,
                    redStatusLabelOf(redStatus));
        }
    }

    /**
     * 管理端详情：申请 + 订单摘要 + 现算可开票额 + 红冲记录。
     *
     * <p>{@code payable} 是**此刻**的实付净额，与 {@code invoice.amount} 不一致说明订单在申请后发生了退款，
     * 前端据此提示「金额已变，开票会被拒，让买家撤销后重新申请」。
     */
    public record Detail(View invoice, BigDecimal payAmount, BigDecimal refundedAmount, BigDecimal refundedFreight,
                         BigDecimal refundedTotal, BigDecimal payable, Integer orderStatus, String orderStatusLabel,
                         List<RedView> reds) {
    }

    /** KPI：待开票与待红冲看全量，其余按区间（已开票/驳回按申请时间，红冲额按红冲日期）。 */
    public record Summary(long pendingCount, BigDecimal pendingAmount, long issuedCount, BigDecimal issuedAmount,
                          long rejectedCount, long pendingRedCount, BigDecimal redAmount) {
    }

    /** 一条红冲登记。 */
    public record RedView(Long id, String redNo, Long invoiceId, Long orderId, String orderNo, String invoiceNo,
                          BigDecimal amount, String redInvoiceNo, LocalDate redDate, String reason,
                          String createdBy, LocalDateTime createdAt) {

        public static RedView of(OrderInvoiceRed entity) {
            return new RedView(entity.getId(), entity.getRedNo(), entity.getInvoiceId(), entity.getOrderId(),
                    entity.getOrderNo(), entity.getInvoiceNo(), money(entity.getAmount()),
                    entity.getRedInvoiceNo(), entity.getRedDate(), entity.getReason(), entity.getCreatedBy(),
                    entity.getCreatedAt());
        }
    }

    /** 红冲登记结果：本次冲了多少、累计冲了多少、还剩多少。 */
    public record RedResult(Long redId, String redNo, BigDecimal amount, BigDecimal redAmount,
                            BigDecimal redRemain, Integer redStatus, String redStatusLabel) {
    }

    /**
     * 可红冲额度（唯一实现）：{@code max(min(票面, 退款合计) − 已红冲, 0)}。
     *
     * <p>取小的两个原因：退款少于票面时只能冲退掉的部分（没退的钱不能凭空冲）；
     * 票面小于退款时被票面封顶（票上没开的金额无法冲）。
     */
    public static BigDecimal redCapOf(BigDecimal invoicedAmount, BigDecimal refundedTotal, BigDecimal redAmount) {
        BigDecimal invoiced = money(invoicedAmount);
        BigDecimal refunded = money(refundedTotal);
        BigDecimal red = money(redAmount);
        return invoiced.min(refunded).subtract(red).max(ZERO).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 票维度红冲状态（派生，不落库）：未开票 / 未退款 → 无需；还有余额 → 待红冲；冲满 → 已红冲。
     */
    public static int redStatusOf(Integer invoiceStatus, BigDecimal invoicedAmount, BigDecimal refundedTotal,
                                  BigDecimal redAmount) {
        if (invoiceStatus == null || invoiceStatus != OrderInvoice.STATUS_ISSUED) {
            return RED_NONE;
        }
        if (money(refundedTotal).compareTo(ZERO) <= 0) {
            return RED_NONE;
        }
        return redCapOf(invoicedAmount, refundedTotal, redAmount).compareTo(ZERO) > 0 ? RED_PENDING : RED_DONE;
    }

    /** 红冲状态文案。 */
    public static String redStatusLabelOf(Integer redStatus) {
        if (redStatus == null) {
            return "";
        }
        return switch (redStatus) {
            case RED_NONE -> "无需红冲";
            case RED_PENDING -> "待红冲";
            case RED_DONE -> "已红冲";
            default -> "未知";
        };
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

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO : value.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }
}
