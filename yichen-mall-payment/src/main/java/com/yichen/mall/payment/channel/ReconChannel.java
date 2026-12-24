package com.yichen.mall.payment.channel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 支付渠道对账单（M54，依赖倒置：对账域只声明「按账期拿渠道流水」，具体渠道后置）。
 *
 * <p>当前实现只有 {@link MockReconChannel}；接真实微信/支付宝对账单下载时新增一个实现即可，
 * {@code ReconService} 的比对、落库、差异判定全部不变。
 */
public interface ReconChannel {

    /** 渠道编码，日志与排查用，如 mock。 */
    String code();

    /** 是否由本实现处理该渠道。 */
    boolean supports(String channel);

    /**
     * 取某账期的渠道流水。
     *
     * @param query      账期与可选的差异注入标记（真实渠道忽略 inject）
     * @param localBills 库内该账期的成功支付单（真实渠道忽略；Mock 据此生成「全对」的账单）
     * @return 渠道侧流水，可能为空；调用方负责比对，不在这里排序或去重
     */
    List<BillLine> billOf(BillQuery query, List<LocalBill> localBills);

    /**
     * 账单查询条件。
     *
     * @param channel   支付渠道编码
     * @param reconDate 账期日
     * @param inject    差异注入标记（channelOnly / localOnly / amountMismatch），仅 Mock 使用
     */
    record BillQuery(String channel, LocalDate reconDate, Set<String> inject) {

        public BillQuery {
            inject = inject == null ? Set.of() : Set.copyOf(inject);
        }
    }

    /**
     * 库内侧的一笔成功支付单。
     *
     * @param payNo   支付单号（与渠道侧的 outTradeNo 对齐，是本仓发起支付时的商户单号）
     * @param orderNo 订单号
     * @param amount  支付金额
     * @param payTime 支付成功时间
     */
    record LocalBill(String payNo, String orderNo, BigDecimal amount, LocalDateTime payTime) {
    }

    /**
     * 渠道侧的一笔流水。
     *
     * @param outTradeNo    商户单号（对应库内 pay_no）
     * @param channelTradeNo 渠道流水号
     * @param amount        渠道记账金额
     * @param paidAt        渠道支付时间
     */
    record BillLine(String outTradeNo, String channelTradeNo, BigDecimal amount, LocalDateTime paidAt) {
    }
}
