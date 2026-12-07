package com.yichen.mall.trade.enums;

import com.yichen.mall.common.exception.BizException;

/**
 * 订单状态机。合法流转：
 * 待支付 → 已支付 / 已取消（用户取消、超时关闭）
 * 已支付 → 已发货
 * 已发货 → 已完成（确认收货）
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
    CANCELLED(4);

    private final int code;

    OrderStatus(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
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
     */
    public void checkTransitTo(OrderStatus target) {
        boolean allowed = switch (this) {
            case UNPAID -> target == PAID || target == CANCELLED;
            case PAID -> target == SHIPPED;
            case SHIPPED -> target == COMPLETED;
            default -> false;
        };
        if (!allowed) {
            throw new BizException("订单状态不允许从 " + this + " 变更为 " + target);
        }
    }
}
