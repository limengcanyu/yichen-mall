package com.yichen.mall.trade.enums;

import com.yichen.mall.common.exception.BizException;

/**
 * 退款单状态机。
 *
 * <p>合法流转只有三条：待审核 → 已退款（同意）、待审核 → 已拒绝、待审核 → 已撤销（买家）。
 * 已退款/已拒绝/已撤销都是终态，任何「再改一次」的请求都应被条件更新挡住，
 * 避免重复退款。
 */
public enum RefundStatus {

    /** 待审核 */
    PENDING(0, "待审核"),
    /** 已退款 */
    REFUNDED(1, "已退款"),
    /** 已拒绝 */
    REJECTED(2, "已拒绝"),
    /** 已撤销 */
    CANCELLED(3, "已撤销");

    private final int code;
    private final String label;

    RefundStatus(int code, String label) {
        this.code = code;
        this.label = label;
    }

    public int getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public static RefundStatus of(int code) {
        for (RefundStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new BizException("非法退款单状态：" + code);
    }

    /** 是否可执行审核/撤销（只有待审核可动）。 */
    public boolean pending() {
        return this == PENDING;
    }
}
