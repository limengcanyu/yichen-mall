package com.yichen.mall.trade.enums;

import com.yichen.mall.common.exception.BizException;

/**
 * 订单状态机。合法流转：
 * 待支付 → 已支付 / 已取消（用户取消、超时关闭）
 * 已支付 → 已发货
 * 已发货 → 已完成（确认收货）
 * 已支付 / 已发货 / 已完成 → 退款中（整单售后申请，部分售后不改订单状态）
 * 退款中 → 已退款（商家同意并退款到账）
 * 已支付 / 已发货 / 已完成 → 已退款（分次售后把剩余明细退完，中途未进过 5）
 * 退款中 → 申请前状态（商家拒绝、买家撤销，回退目标由退款单的 order_status_before 决定）
 */
public enum OrderStatus {

    /** 待支付 */
    UNPAID(0),
    /** 已支付 */
    PAID(1),
    /** 已发货 */
    SHIPPED(2),
    /** 已完成 */
    COMPLETED(3),
    /** 已取消 */
    CANCELLED(4),
    /** 退款中（有退款单待审核） */
    REFUNDING(5),
    /** 已退款 */
    REFUNDED(6);

    private final int code;

    OrderStatus(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    /**
     * 状态中文名，**管理端口径**（`1 待发货` / `2 已发货`），与后台订单页签文案一致。
     *
     * <p>M46 批量发货的预览与执行结果要给运营看「这单现在是什么状态」，中文映射放枚举里，
     * 避免每个调用方各写一份 switch。H5 用的是买家口径（`2 待收货`），不要拿这个方法去做买家文案。
     */
    public String getLabel() {
        return switch (this) {
            case UNPAID -> "待支付";
            case PAID -> "待发货";
            case SHIPPED -> "已发货";
            case COMPLETED -> "已完成";
            case CANCELLED -> "已取消";
            case REFUNDING -> "退款中";
            case REFUNDED -> "已退款";
        };
    }

    public static OrderStatus of(int code) {
        for (OrderStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new BizException("非法订单状态：" + code);
    }

    /**
     * 校验状态流转是否合法，非法流转抛业务异常。
     *
     * <p>退款失败（拒绝/撤销）需要从「退款中」回到申请前的状态，
     * 这是项目里唯一的回退流转；调用方必须传入退款单记录的 orderStatusBefore，
     * 不允许回退到任意状态。
     */
    public void checkTransitTo(OrderStatus target) {
        boolean allowed = switch (this) {
            case UNPAID -> target == PAID || target == CANCELLED;
            case PAID -> target == SHIPPED || target == REFUNDING || target == REFUNDED;
            case SHIPPED -> target == COMPLETED || target == REFUNDING || target == REFUNDED;
            case COMPLETED -> target == REFUNDING || target == REFUNDED;
            case REFUNDING -> target == REFUNDED || target == PAID
                    || target == SHIPPED || target == COMPLETED;
            default -> false;
        };
        if (!allowed) {
            throw new BizException("订单状态不允许从 " + this + " 变更为 " + target);
        }
    }

    /** 该状态是否允许买家发起退款申请。 */
    public boolean refundable() {
        return this == PAID || this == SHIPPED || this == COMPLETED;
    }
}
