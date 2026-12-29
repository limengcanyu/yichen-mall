package com.yichen.mall.replenish.service;

import com.yichen.mall.payment.spi.PayAccountResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 回款归户的 server 侧实现（M73 起，M75 加结账判断）。
 *
 * <p>依赖方向 {@code server → payment} 是允许的（server 是聚合启动层，已依赖 payment 模块）；
 * 反过来 payment 只认 {@link PayAccountResolver} 接口，<b>不 import 任何 replenish 包</b>
 * ——这条由 {@code PaymentModuleIsolationTest} 静态守门。
 *
 * <p><b>锁账不阻断交易</b>（M75）：解析到的账户若在回款日已结账，返回 {@code null}，
 * 这笔回款留在「未归户回款」里，等人工反结账后再归——把已到账的钱挂到冻结的历史区间上，
 * 会让快照立刻失真；而让支付失败则是更糟的选择。
 */
@Component
public class PaymentAccountChannelResolver implements PayAccountResolver {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentAccountChannelResolver.class);

    private final PaymentAccountService accountService;
    private final AccountLockGuard lockGuard;

    public PaymentAccountChannelResolver(PaymentAccountService accountService, AccountLockGuard lockGuard) {
        this.accountService = accountService;
        this.lockGuard = lockGuard;
    }

    @Override
    public Binding resolve(String channelCode) {
        PaymentAccountService.AccountChannelBinding binding = accountService.resolveByChannel(channelCode);
        return binding == null ? null : new Binding(binding.accountId(), binding.accountName());
    }

    @Override
    public Binding resolve(String channelCode, LocalDateTime payTime) {
        Binding binding = resolve(channelCode);
        if (binding == null || payTime == null) {
            return binding;
        }
        if (lockGuard.lockedOn(binding.accountId(), payTime.toLocalDate()) != null) {
            LOG.warn("渠道 {} 的回款日 {} 已结账，回款留在未归户（账户 {}）",
                    channelCode, payTime.toLocalDate(), binding.accountId());
            return null;
        }
        return binding;
    }
}
