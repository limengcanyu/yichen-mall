package com.yichen.mall.trade.service;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 补款支付网关（交易域声明，支付域实现）。
 *
 * <p>与 {@link RefundGateway} 同向：trade 不依赖 payment，避免模块成环。
 * 补款单不复用订单支付单，这里的预下单只借渠道参数，不写 {@code oms_pay_record}。
 */
public interface DiffPayGateway {

    /**
     * 渠道预下单：返回唤起支付所需参数（mock 返回收银台信息与回调报文）。
     */
    Map<String, Object> prepay(String payNo, BigDecimal amount, String channelCode);
}
