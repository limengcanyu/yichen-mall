package com.yichen.mall.payment.channel;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.payment.entity.PayRecord;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 支付渠道抽象（策略接口）。
 *
 * <p>每个支付渠道一个实现，Spring 注入为 Bean；
 * {@code PaymentService} 按 payRecord.channel 路由到对应实现。
 * 新增渠道（如银联）只需新增实现类，不改支付主流程。
 */
public interface PaymentChannel {

    /** 渠道编码，与 {@link com.yichen.mall.payment.enums.PayChannelType#getCode()} 一致 */
    String getType();

    /**
     * 创建支付（预下单）：调用渠道下单接口，返回唤起支付所需的参数。
     * 例如微信返回 prepay_id 相关参数、支付宝返回表单/跳转串、mock 返回模拟收银台信息。
     */
    Map<String, Object> prepay(PayRecord payRecord);

    /**
     * 校验并解析渠道异步回调报文。
     * 返回支付单号；校验失败抛 {@link com.yichen.mall.common.exception.BizException}。
     */
    String parseNotify(String callbackBody);

    /**
     * 解析回调详情（支付单号 + 金额 + 时间戳 + 随机串）。
     *
     * <p>默认实现只取支付单号，供未接入的渠道/旧报文使用；
     * 能拿到金额与随机串的渠道应覆盖本方法，服务层据此做金额一致性与防重放校验。
     */
    default PaymentNotify parseNotifyDetail(String callbackBody) {
        return new PaymentNotify(parseNotify(callbackBody), null, null, null);
    }

    /**
     * 发起退款：把已收的钱退回去，返回渠道退款单号。
     *
     * <p>默认实现直接拒绝——未接入真实退款的渠道必须显式实现，
     * 绝不允许「以为退了其实没退」。渠道实现应按 refundNo（由调用方以支付单号派生）
     * 保证幂等，同一笔退款重复调用不产生二次资金流。
     */
    default String refund(String payNo, BigDecimal amount) {
        throw new BizException("该渠道暂不支持退款：" + getType());
    }
}
