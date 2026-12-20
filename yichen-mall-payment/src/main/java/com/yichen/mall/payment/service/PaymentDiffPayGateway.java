package com.yichen.mall.payment.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.trade.service.DiffPayGateway;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 补款支付网关实现：把交易域的「补款预下单」转成渠道调用。
 *
 * <p>补款单不复用 {@code oms_pay_record}，这里只构造一个只读 {@link PayRecord} 视图喂给渠道，
 * 不落库、不驱动订单状态机、不扣库存。渠道按 payNo（{@code {refundNo}P}）幂等。
 */
@Service
public class PaymentDiffPayGateway implements DiffPayGateway {

    private final Map<String, PaymentChannel> channels;

    public PaymentDiffPayGateway(List<PaymentChannel> channelList) {
        this.channels = channelList.stream()
                .collect(Collectors.toMap(PaymentChannel::getType, Function.identity()));
    }

    @Override
    public Map<String, Object> prepay(String payNo, BigDecimal amount, String channelCode) {
        PaymentChannel channel = channels.get(channelCode);
        if (channel == null) {
            throw new BizException("不支持的支付渠道：" + channelCode);
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException("补款金额必须大于 0");
        }
        PayRecord view = new PayRecord();
        view.setPayNo(payNo);
        view.setChannel(channelCode);
        view.setAmount(amount);
        view.setStatus(0);
        return channel.prepay(view);
    }
}
