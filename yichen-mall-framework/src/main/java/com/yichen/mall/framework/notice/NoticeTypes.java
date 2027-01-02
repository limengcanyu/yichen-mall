package com.yichen.mall.framework.notice;

import java.util.List;

/**
 * 站内通知的事件码与分类（M93）：事件码、中文名、分类三者的唯一来源。
 *
 * <p>页面筛选下拉、台账「类型」列、模板 {@code switch} 都读这里，避免同一个事件在
 * 「写的时候叫 ORDER_SHIPPED、显示的时候叫已发货」两处各写一份。
 */
public final class NoticeTypes {

    /** 分类：交易（下单付款/发货）。 */
    public static final int CATEGORY_TRADE = 1;

    /** 分类：售后（退货、退款、换货）。 */
    public static final int CATEGORY_AFTERSALE = 2;

    /** 分类：会员（商品咨询回复等，本版由 M94 的 CONSULT_REPLIED 使用）。 */
    public static final int CATEGORY_MEMBER = 3;

    public static final String ORDER_PAID = "ORDER_PAID";

    public static final String ORDER_SHIPPED = "ORDER_SHIPPED";

    public static final String REFUND_WAIT_RETURN = "REFUND_WAIT_RETURN";

    public static final String REFUND_DONE = "REFUND_DONE";

    public static final String EXCHANGE_RESHIPPED = "EXCHANGE_RESHIPPED";

    /** 商品咨询已回复（M94，分类为会员）。 */
    public static final String CONSULT_REPLIED = "CONSULT_REPLIED";

    /** 全部事件码，固定顺序（页面下拉与文档同序）。 */
    public static final List<String> ALL =
            List.of(ORDER_PAID, ORDER_SHIPPED, REFUND_WAIT_RETURN, REFUND_DONE, EXCHANGE_RESHIPPED,
                    CONSULT_REPLIED);

    private NoticeTypes() {
    }

    /** 事件码是否已登记；未登记的码不参与筛选（视为「全部」）。 */
    public static boolean known(String type) {
        return type != null && ALL.contains(type.trim().toUpperCase());
    }

    /** 事件码 → 分类；未登记按交易处理（不让一条脏码把消息藏进不存在的分类）。 */
    public static int categoryOf(String type) {
        if (REFUND_WAIT_RETURN.equals(type) || REFUND_DONE.equals(type)
                || EXCHANGE_RESHIPPED.equals(type)) {
            return CATEGORY_AFTERSALE;
        }
        if (CONSULT_REPLIED.equals(type)) {
            return CATEGORY_MEMBER;
        }
        return CATEGORY_TRADE;
    }

    /** 事件码 → 中文名（台账与详情展示用）。 */
    public static String nameOf(String type) {
        if (type == null) {
            return "未知";
        }
        return switch (type) {
            case ORDER_PAID -> "支付成功";
            case ORDER_SHIPPED -> "已发货";
            case REFUND_WAIT_RETURN -> "退货申请已通过";
            case REFUND_DONE -> "退款已到账";
            case EXCHANGE_RESHIPPED -> "换货已补发";
            case CONSULT_REPLIED -> "商品咨询已回复";
            default -> "未知";
        };
    }
}
