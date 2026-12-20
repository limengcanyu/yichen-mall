package com.yichen.mall.payment.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.channel.PaymentNotify;
import com.yichen.mall.trade.service.RefundDiffPayService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 换货补款回调：渠道验签 → 交给交易域复核金额并结算。
 *
 * <p>幂等不靠随机串去重：补款单状态是「0 → 1」条件更新，重复回调只会命中已支付分支并返回
 * success，不会重复到账；这与「同一随机串重放」是两件事，渠道重试不应被当成攻击拒掉。
 */
@Service
public class DiffPayNotifyService {

    private final Map<String, PaymentChannel> channels;
    private final RefundDiffPayService refundDiffPayService;

    public DiffPayNotifyService(List<PaymentChannel> channelList,
                                RefundDiffPayService refundDiffPayService) {
        this.channels = channelList.stream()
                .collect(Collectors.toMap(PaymentChannel::getType, Function.identity()));
        this.refundDiffPayService = refundDiffPayService;
    }

    public String handle(String channelCode, String callbackBody) {
        PaymentChannel channel = channels.get(channelCode);
        if (channel == null) {
            throw new BizException("不支持的支付渠道：" + channelCode);
        }
        PaymentNotify notify = channel.parseNotifyDetail(callbackBody);
        if (notify.payNo() == null || notify.payNo().isBlank()) {
            throw new BizException("补款回调缺少补款单号");
        }
        return refundDiffPayService.handleNotify(notify.payNo(), channelCode, notify.amount(),
                callbackBody);
    }
}
