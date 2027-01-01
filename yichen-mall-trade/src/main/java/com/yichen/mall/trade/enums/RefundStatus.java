package com.yichen.mall.trade.enums;

import com.yichen.mall.common.exception.BizException;

/**
 * 退款单状态机。
 *
 * <p>仅退款：待审核 → 已退款（同意）、待审核 → 已拒绝、待审核 → 已撤销（买家）。
 * <p>退货退款：待审核 → 待买家退货（审核通过）→ 待商家收货（买家填单）→ 已退款（商家收货确认），
 * 待买家退货可撤销，待商家收货可由商家按「验货不符」拒绝。
 * <p>换货：与退货退款共用前四步，商家收货后转「待商家补发」，补发后「换货完成」；
 * 换到更贵规格时先停在「待买家补款」（8），补款到账再转「待商家补发」。
 * <p>已退款/已拒绝/已撤销/已超时关闭是终态，任何「再改一次」的请求都应被条件更新挡住，避免重复退款。
 * <p>M86 追加「9 已超时关闭」：待买家退货超时未寄回时由定时任务/管理端手动触发关闭，
 * 只释放额度与名额、不动库存与资金，与「3 已撤销」（买家意志）、「2 已拒绝」（商家意志）区分开。
 *
 * <p>码值只追加不重排：0~3 自 v0.4 已上线，库里已有数据。
 */
public enum RefundStatus {

    /** 待审核 */
    PENDING(0, "待审核"),
    /** 已退款 */
    REFUNDED(1, "已退款"),
    /** 已拒绝 */
    REJECTED(2, "已拒绝"),
    /** 已撤销 */
    CANCELLED(3, "已撤销"),
    /** 待买家退货（退货退款审核通过，等买家寄回并填单号） */
    WAIT_RETURN(4, "待买家退货"),
    /** 待商家收货（买家已填退货物流，等商家验货确认） */
    WAIT_RECEIVE(5, "待商家收货"),
    /** 待商家补发（换货：商家已收到退回商品，等补发新货） */
    WAIT_RESHIP(6, "待商家补发"),
    /** 换货完成（商家已补发并填写物流） */
    EXCHANGED(7, "换货完成"),
    /** 待买家补款（换到更贵规格：商家收货后等买家补差价，补款到账才补发） */
    WAIT_DIFF_PAY(8, "待买家补款"),
    /** 已超时关闭（M86：待买家退货超时未寄回，系统自动关闭；终态，不占名额与额度） */
    CLOSED(9, "已超时关闭");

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

    /** 是否可执行审核（只有待审核可动）。 */
    public boolean pending() {
        return this == PENDING;
    }

    /** 是否还在流程中（会占用订单的售后额度，禁止同一订单再发起新售后）。 */
    public boolean inProgress() {
        return this == PENDING || this == WAIT_RETURN || this == WAIT_RECEIVE
                || this == WAIT_RESHIP || this == WAIT_DIFF_PAY;
    }

    /** 是否已退款（计入「已退数量」，用于判断明细还能退几件）。 */
    public boolean refunded() {
        return this == REFUNDED;
    }

    /** 是否换货完成（计入「已售后件数」，同一件不能反复换）。 */
    public boolean exchanged() {
        return this == EXCHANGED;
    }

    /** 是否超时关闭（终态：不占名额、不占额度、件数不进已退/已换）。 */
    public boolean closed() {
        return this == CLOSED;
    }
}
