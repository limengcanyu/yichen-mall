package com.yichen.mall.framework.notice;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 站内通知的文案模板（M93）：5 个事件，标题与正文的唯一来源。
 *
 * <p>业务侧只传业务字段（单号、金额、承运商、运单号、件数、天数），**不拼字符串**——
 * 同一件事的文案一旦散在三个 service 里，改一次口径就要改三处、还不一定改全。
 *
 * <p>截断按 Unicode 码点做（不按 char，避免把 emoji 或扩展汉字切成半个），
 * 超长补 {@code …}，**不抛异常**：文案过长不是业务错误，不能因此让发货失败。
 */
public final class NoticeTemplates {

    static final int TITLE_MAX = 64;

    static final int CONTENT_MAX = 255;

    private NoticeTemplates() {
    }

    /** 买家：支付成功。 */
    public static NoticeMessage paid(Long userId, Long orderId, String orderNo, BigDecimal payAmount) {
        String title = "支付成功";
        String content = "订单「" + text(orderNo) + "」已付款 " + money(payAmount) + " 元，商家将尽快发货。";
        return message(userId, NoticeTypes.ORDER_PAID, title, content, "order", orderId, orderNo);
    }

    /** 买家：已发货（只在首发那一次发，追加包裹不重发）。 */
    public static NoticeMessage shipped(Long userId, Long orderId, String orderNo,
                                        String company, String trackingNo, int quantity) {
        String title = "已发货";
        String content = "订单「" + text(orderNo) + "」已由「" + text(company) + "」发出，运单号 "
                + text(trackingNo) + "，共 " + Math.max(quantity, 0) + " 件。";
        return message(userId, NoticeTypes.ORDER_SHIPPED, title, content, "order", orderId, orderNo);
    }

    /** 买家：退货申请已通过，待寄回。 */
    public static NoticeMessage waitReturn(Long userId, Long refundId, String refundNo, int days) {
        String title = "退货申请已通过";
        String content = "售后单「" + text(refundNo) + "」已通过审核，请在 " + Math.max(days, 0)
                + " 天内寄回商品，超时系统将自动关闭售后。";
        return message(userId, NoticeTypes.REFUND_WAIT_RETURN, title, content, "refund", refundId, refundNo);
    }

    /** 买家：退款已到账（仅退款在同意时、退货退款在商家确认收货时）。 */
    public static NoticeMessage refundDone(Long userId, Long refundId, String refundNo,
                                           String orderNo, BigDecimal amount) {
        String title = "退款已到账";
        String content = "订单「" + text(orderNo) + "」退款 " + money(amount)
                + " 元已原路退回，到账时间以支付渠道为准（售后单「" + text(refundNo) + "」）。";
        return message(userId, NoticeTypes.REFUND_DONE, title, content, "refund", refundId, refundNo);
    }

    /** 买家：换货已补发。 */
    public static NoticeMessage exchangeReshipped(Long userId, Long refundId, String refundNo,
                                                 String company, String trackingNo) {
        String title = "换货已补发";
        String content = "售后单「" + text(refundNo) + "」换货已补发，「" + text(company)
                + "」运单号 " + text(trackingNo) + "。";
        return message(userId, NoticeTypes.EXCHANGE_RESHIPPED, title, content, "refund", refundId, refundNo);
    }

    /** 买家：商品咨询已回复（M94，分类为会员）。回复摘要按 60 码点收，正文整体仍受 255 兜底。 */
    public static NoticeMessage consultReplied(Long userId, Long consultId, String spuName, String replyContent) {
        String title = "商品咨询已回复";
        String content = "您咨询的商品「" + text(spuName) + "」已有回复：" + text(clip(replyContent, 60));
        return message(userId, NoticeTypes.CONSULT_REPLIED, title, content, "consult", consultId,
                bizNoOf(consultId));
    }

    /** 咨询编号由主键派生（{@code C000123}），不另存单号列——少一列就少一处会不同步的事实。 */
    static String bizNoOf(Long consultId) {
        if (consultId == null || consultId <= 0) {
            return "-";
        }
        return String.format("C%06d", consultId);
    }

    private static NoticeMessage message(Long userId, String type, String title, String content,
                                         String bizType, Long bizId, String bizNo) {
        return new NoticeMessage(NoticeMessage.memberIdOf(userId), NoticeTypes.categoryOf(type), type,
                clip(title, TITLE_MAX), clip(content, CONTENT_MAX), bizType, bizId, clip(bizNo, 64));
    }

    /** 金额统一两位小数；空值按 0.00（模板只在该有金额的事件里用）。 */
    static String money(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 空串兜成 {@code -}，避免出现「运单号 」。 */
    static String text(String raw) {
        return raw == null || raw.isBlank() ? "-" : raw.trim();
    }

    /** 按码点截断，超长补 {@code …}；null 返回空串。 */
    static String clip(String raw, int max) {
        if (raw == null) {
            return "";
        }
        if (raw.codePointCount(0, raw.length()) <= max) {
            return raw;
        }
        int end = raw.offsetByCodePoints(0, max - 1);
        return raw.substring(0, end) + "…";
    }
}
