package com.yichen.mall.payment.spi;

import java.time.LocalDateTime;

/**
 * 回款归户解析器（M73）：支付成功后按渠道找到「钱进了哪个资金账户」。
 *
 * <p><b>为什么是 SPI 而不是直接调账户服务</b>：账户域在 {@code yichen-mall-server}，
 * 而支付成功链路在 {@code yichen-mall-payment}；{@code payment → server} 的反向依赖不允许，
 * 所以在 payment 侧只留接口，由 server 实现（{@code PaymentAccountChannelResolver}）。
 *
 * <p>实现缺失（例如只跑 payment 模块的切片测试）、渠道没绑账户、解析抛异常——
 * 三种情况都<b>只跳过归户，绝不阻断支付</b>（同 M32 积分结算、M33 评价奖励的处理）。
 */
public interface PayAccountResolver {

    /**
     * 按渠道解析归户账户。
     *
     * @param channelCode 支付渠道编码：mock / wechat / alipay
     * @return 绑定的账户（id + 名称快照）；没绑或渠道为空返回 {@code null}
     */
    Binding resolve(String channelCode);

    /**
     * 按渠道 + 回款日期解析（M75）：账户在该日期已结账时返回 {@code null}，
     * 该笔回款留在「未归户」等人工处理（<b>锁账不阻断交易</b>：钱已经到账，不能因为账务动作把支付搞挂）。
     *
     * <p>默认实现刻意退回老方法：没有账户域（切片测试、未装 server 实现）时行为与 M73 完全一致。
     *
     * @param channelCode 支付渠道编码
     * @param payTime     支付成功时间；{@code null} 时按老方法处理
     */
    default Binding resolve(String channelCode, LocalDateTime payTime) {
        return resolve(channelCode);
    }

    /** 归户绑定：id 与名称快照，支付成功时一并落到支付单上。 */
    record Binding(Long accountId, String accountName) {
    }
}
