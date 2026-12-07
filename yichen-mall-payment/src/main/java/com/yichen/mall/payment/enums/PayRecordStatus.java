package com.yichen.mall.payment.enums;

/**
 * 支付单状态：0待支付 1成功 2失败 3已关闭。
 */
public enum PayRecordStatus {

    PENDING(0),
    SUCCESS(1),
    FAILED(2),
    CLOSED(3);

    private final int code;

    PayRecordStatus(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static PayRecordStatus of(Integer code) {
        for (PayRecordStatus s : values()) {
            if (s.code == code) {
                return s;
            }
        }
        throw new IllegalArgumentException("未知支付单状态：" + code);
    }
}
