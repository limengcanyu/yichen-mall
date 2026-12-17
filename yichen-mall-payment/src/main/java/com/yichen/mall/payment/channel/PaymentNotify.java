package com.yichen.mall.payment.channel;

import java.math.BigDecimal;

/**
 * 渠道回调解析结果。
 *
 * <p>金额/时间戳/随机串为可选：模拟渠道强制要求（开启验签时），
 * 未接入的真实渠道或旧报文可只给 {@code payNo}，服务层跳过对应校验。
 *
 * @param payNo     支付单号（必填）
 * @param amount    渠道回报金额（可为空）
 * @param timestamp 回调用 UTC 秒级时间戳（可为空）
 * @param nonce     回调随机串，用于去重防重放（可为空）
 */
public record PaymentNotify(String payNo, BigDecimal amount, Long timestamp, String nonce) {
}
