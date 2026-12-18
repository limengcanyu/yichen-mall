package com.yichen.mall.trade.service;

import java.math.BigDecimal;

/**
 * 退款渠道网关（依赖倒置：交易域只声明「要退钱」，支付域负责找到渠道去执行）。
 *
 * <p>由 `yichen-mall-payment` 提供实现：按订单最近一笔支付成功的记录路由到对应渠道。
 * 这样交易域不反向依赖支付域（payment → trade），模块依赖方向保持不变。
 */
public interface RefundGateway {

    /**
     * 发起退款。
     *
     * @param orderId  订单 ID
     * @param refundNo 退款单号（用于渠道幂等与对账）
     * @param amount   退款金额
     * @return 渠道退款单号
     */
    RefundResult refund(Long orderId, String refundNo, BigDecimal amount);

    /**
     * 退款结果。
     *
     * @param channel    渠道编码
     * @param refundNo   渠道退款单号
     */
    record RefundResult(String channel, String refundNo) {
    }
}
