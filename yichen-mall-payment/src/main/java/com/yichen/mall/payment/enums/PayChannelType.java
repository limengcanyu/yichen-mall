package com.yichen.mall.payment.enums;

import com.yichen.mall.common.exception.BizException;

import java.util.Arrays;

/**
 * 支付渠道类型。
 */
public enum PayChannelType {

    /** 模拟支付（本地/测试环境闭环用） */
    MOCK("mock"),
    /** 微信支付（V3 接口，后续接入） */
    WECHAT("wechat"),
    /** 支付宝（后续接入） */
    ALIPAY("alipay");

    private final String code;

    PayChannelType(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    /** 按渠道编码解析，未接入或非法渠道抛业务异常。 */
    public static PayChannelType of(String code) {
        return Arrays.stream(values())
                .filter(t -> t.code.equalsIgnoreCase(code))
                .findFirst()
                .orElseThrow(() -> new BizException("不支持的支付渠道：" + code));
    }
}
