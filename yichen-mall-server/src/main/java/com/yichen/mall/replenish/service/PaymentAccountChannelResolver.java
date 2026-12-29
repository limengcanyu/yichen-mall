package com.yichen.mall.replenish.service;

import com.yichen.mall.payment.spi.PayAccountResolver;
import org.springframework.stereotype.Component;

/**
 * 回款归户的 server 侧实现（M73）：把 payment 模块的 SPI 接到账户主数据上。
 *
 * <p>依赖方向 {@code server → payment} 是允许的（server 是聚合启动层，已依赖 payment 模块）；
 * 反过来 payment 只认 {@link PayAccountResolver} 接口，<b>不 import 任何 replenish 包</b>
 * ——这条由 {@code PaymentModuleIsolationTest} 静态守门。
 */
@Component
public class PaymentAccountChannelResolver implements PayAccountResolver {

    private final PaymentAccountService accountService;

    public PaymentAccountChannelResolver(PaymentAccountService accountService) {
        this.accountService = accountService;
    }

    @Override
    public Binding resolve(String channelCode) {
        PaymentAccountService.AccountChannelBinding binding = accountService.resolveByChannel(channelCode);
        return binding == null ? null : new Binding(binding.accountId(), binding.accountName());
    }
}
