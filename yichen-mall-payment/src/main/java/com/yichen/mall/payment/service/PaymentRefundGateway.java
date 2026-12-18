package com.yichen.mall.payment.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.trade.service.RefundGateway;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 退款网关实现：把交易域的「退钱」请求转成支付渠道调用。
 *
 * <p>交易域（yichen-mall-trade）只声明 {@link RefundGateway}，实现在支付域，
 * 这样模块依赖方向仍是 payment → trade，不会成环。
 *
 * <p>v2 起支持部分退款：金额只要求「大于 0 且不超过该笔支付」，同一笔支付可多次退款
 * （累计上限由交易域的 {@code oms_order.refunded_amount} 条件累加把关）。
 * 渠道侧按 {@code refundNo} 幂等，重复提交同一退款单不会重复出款。
 */
@Service
public class PaymentRefundGateway implements RefundGateway {

    private final PayRecordMapper payRecordMapper;
    private final Map<String, PaymentChannel> channels;

    public PaymentRefundGateway(PayRecordMapper payRecordMapper, List<PaymentChannel> channelList) {
        this.payRecordMapper = payRecordMapper;
        this.channels = channelList.stream()
                .collect(Collectors.toMap(PaymentChannel::getType, Function.identity()));
    }

    @Override
    public RefundResult refund(Long orderId, String refundNo, BigDecimal amount) {
        PayRecord record = payRecordMapper.selectSuccessByOrderId(orderId);
        if (record == null) {
            throw new BizException("该订单没有支付成功的记录，无法退款");
        }
        PaymentChannel channel = channels.get(record.getChannel());
        if (channel == null) {
            throw new BizException("不支持的支付渠道：" + record.getChannel());
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException("退款金额必须大于 0");
        }
        if (record.getAmount() != null && record.getAmount().compareTo(amount) < 0) {
            throw new BizException("退款金额超过该笔支付金额");
        }
        String channelRefundNo = channel.refund(record.getPayNo(), amount);
        return new RefundResult(record.getChannel(), channelRefundNo);
    }
}
