package com.yichen.mall.trade.service;

import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.entity.RefundPay;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.mapper.RefundPayMapper;
import com.yichen.mall.trade.support.DiffPayWindow;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 换货补收差价：补款单的创建、查询、确认与线下收款。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>只有「待买家补款(8)」的换货单能建补款单，金额取售后单快照，不接受前端传金额；</li>
 *   <li>补款单号 {@code {refundNo}P} 唯一：重复下单复用待支付单，不会堆出一串废单；</li>
 *   <li>补款到账才推进状态：{@code 8 → 6} 与「补款单 0 → 1」同事务，渠道失败整笔回滚可重试。</li>
 * </ol>
 *
 * <p>补款只动钱：不动库存、不改订单状态、不占 {@code refunded_amount}。
 */
@Service
public class RefundDiffPayService {

    /** 补款单待支付。 */
    public static final int PAY_PENDING = 0;
    /** 补款单已支付。 */
    public static final int PAY_PAID = 1;

    /** 差价方向：补收。 */
    public static final int DIRECTION_COLLECT = 2;
    /** 差价方向：退（M17）。 */
    public static final int DIRECTION_REFUND = 1;

    private static final String PAY_NO_SUFFIX = "P";
    private static final String OFFLINE_CHANNEL = "offline";

    private final RefundMapper refundMapper;
    private final RefundPayMapper refundPayMapper;
    private final ObjectProvider<DiffPayGateway> diffPayGatewayProvider;
    private final DiffPayWindow diffPayWindow;

    public RefundDiffPayService(RefundMapper refundMapper, RefundPayMapper refundPayMapper,
                                ObjectProvider<DiffPayGateway> diffPayGatewayProvider,
                                DiffPayWindow diffPayWindow) {
        this.refundMapper = refundMapper;
        this.refundPayMapper = refundPayMapper;
        this.diffPayGatewayProvider = diffPayGatewayProvider;
        this.diffPayWindow = diffPayWindow;
    }

    /** 买家发起补款：复用待支付单，返回渠道唤起参数。 */
    @Transactional
    public Map<String, Object> create(Long userId, Long refundId, String channelCode) {
        Refund refund = requireOwned(userId, refundId);
        requireWaitDiffPay(refund);
        RefundPay pay = latestOrCreate(refund, channelCode);
        if (pay.getStatus() != null && pay.getStatus() == PAY_PAID) {
            throw new BizException("补款已到账，请等待商家补发");
        }
        DiffPayGateway gateway = diffPayGatewayProvider.getIfAvailable();
        if (gateway == null) {
            throw new BizException("支付渠道未就绪，请稍后再试");
        }
        Map<String, Object> params = gateway.prepay(pay.getPayNo(), pay.getAmount(),
                pay.getChannel());
        Map<String, Object> result = new LinkedHashMap<>(params);
        result.put("payNo", pay.getPayNo());
        result.put("amount", pay.getAmount());
        result.put("deadline", diffPayWindow.deadline(refund.getReceiveTime()));
        return result;
    }

    /** 买家查补款状态：未发起过返回 null。 */
    public Map<String, Object> status(Long userId, Long refundId) {
        requireOwned(userId, refundId);
        return describe(refundMapper.selectById(refundId));
    }

    /** 用户侧确认（MOCK 收银台按钮）：幂等，已到账直接返回。 */
    @Transactional
    public void confirmByUser(Long userId, Long refundId, String payNo, String callbackBody) {
        Refund refund = requireOwned(userId, refundId);
        RefundPay pay = refundPayMapper.selectForUpdateByPayNo(payNo);
        if (pay == null || !refundId.equals(pay.getRefundId())) {
            throw new BizException("补款单不存在");
        }
        if (pay.getStatus() != null && pay.getStatus() == PAY_PAID) {
            return;
        }
        requireWaitDiffPay(refund);
        settle(pay, refund, callbackBody);
    }

    /**
     * 渠道回调：验签由支付域完成，这里复核渠道与金额后结算；重复回调返回 success。
     *
     * @return 渠道要求的固定应答
     */
    @Transactional
    public String handleNotify(String payNo, String channelCode, BigDecimal amount,
                               String callbackBody) {
        RefundPay pay = refundPayMapper.selectForUpdateByPayNo(payNo);
        if (pay == null) {
            throw new BizException("补款单不存在");
        }
        if (!channelCode.equals(pay.getChannel())) {
            throw new BizException("支付渠道与补款单不一致");
        }
        if (amount != null && pay.getAmount() != null
                && pay.getAmount().compareTo(amount) != 0) {
            throw new BizException("回调金额与补款单不一致");
        }
        if (pay.getStatus() != null && pay.getStatus() == PAY_PAID) {
            return "success";
        }
        Refund refund = refundMapper.selectById(pay.getRefundId());
        if (refund == null) {
            throw new BizException("补款单对应的售后单不存在");
        }
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.WAIT_DIFF_PAY) {
            throw new BizException("售后单不在待补款状态");
        }
        settle(pay, refund, callbackBody);
        return "success";
    }

    /** 商家线下收款：待支付单直接落已支付（没有补款单则补建一张 offline 单）。 */
    @Transactional
    public void offline(Long refundId, String note, String operator) {
        Refund refund = refundMapper.selectById(refundId);
        if (refund == null) {
            throw new BizException("售后单不存在");
        }
        requireWaitDiffPay(refund);
        LocalDateTime now = LocalDateTime.now();
        RefundPay pay = refundPayMapper.selectLatestByRefundId(refundId);
        if (pay == null) {
            pay = newPay(refund, OFFLINE_CHANNEL);
            insertPay(pay);
        }
        if (pay.getStatus() != null && pay.getStatus() == PAY_PAID) {
            throw new BizException("补款已到账，请刷新后重试");
        }
        if (refundPayMapper.markOfflinePaid(pay.getId(), now, note) == 0) {
            throw new BizException("补款单状态已变更，请刷新后重试");
        }
        if (refundMapper.transitToWaitReshipAfterDiffPay(refundId, now) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
    }

    /** 补款截止时间：从商家收货时间起算，未收货或方向不是补收时为 null。 */
    public LocalDateTime deadline(Refund refund) {
        if (!needsCollect(refund)) {
            return null;
        }
        return diffPayWindow.deadline(refund.getReceiveTime());
    }

    /** 补款信息：无补款单返回 null；有则带状态、金额、时间与线下备注。 */
    public Map<String, Object> describe(Refund refund) {
        if (refund == null) {
            return null;
        }
        RefundPay pay = refundPayMapper.selectLatestByRefundId(refund.getId());
        if (pay == null) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("payNo", pay.getPayNo());
        map.put("channel", pay.getChannel());
        map.put("amount", pay.getAmount());
        map.put("status", pay.getStatus());
        map.put("statusLabel", pay.getStatus() != null && pay.getStatus() == PAY_PAID
                ? "已到账" : "待支付");
        map.put("payTime", pay.getPayTime());
        map.put("payerNote", pay.getPayerNote());
        map.put("deadline", diffPayWindow.deadline(refund.getReceiveTime()));
        return map;
    }

    private RefundPay latestOrCreate(Refund refund, String channelCode) {
        RefundPay pay = refundPayMapper.selectLatestByRefundId(refund.getId());
        if (pay != null) {
            return pay;
        }
        RefundPay created = newPay(refund, channelCode);
        try {
            insertPay(created);
            return created;
        } catch (DuplicateKeyException e) {
            // 并发创建：唯一键挡住后，回读对方那张待支付单
            RefundPay existing = refundPayMapper.selectLatestByRefundId(refund.getId());
            if (existing == null) {
                throw new BizException("补款单创建失败，请稍后重试");
            }
            return existing;
        }
    }

    private RefundPay newPay(Refund refund, String channelCode) {
        RefundPay pay = new RefundPay();
        pay.setTenantId(TenantContext.getTenantId());
        pay.setPayNo(refund.getRefundNo() + PAY_NO_SUFFIX);
        pay.setRefundId(refund.getId());
        pay.setRefundNo(refund.getRefundNo());
        pay.setOrderId(refund.getOrderId());
        pay.setOrderNo(refund.getOrderNo());
        pay.setUserId(refund.getUserId());
        pay.setChannel(channelCode);
        pay.setAmount(refund.getDiffAmount().setScale(2, java.math.RoundingMode.HALF_UP));
        pay.setStatus(PAY_PENDING);
        return pay;
    }

    private void insertPay(RefundPay pay) {
        refundPayMapper.insert(pay);
    }

    private void settle(RefundPay pay, Refund refund, String callbackBody) {
        LocalDateTime now = LocalDateTime.now();
        if (refundPayMapper.markPaid(pay.getId(), now, callbackBody) == 0) {
            return; // 并发下另一笔已结算，按幂等处理
        }
        if (refundMapper.transitToWaitReshipAfterDiffPay(refund.getId(), now) == 0) {
            throw new BizException("售后单状态已变更，请刷新后重试");
        }
    }

    private boolean needsCollect(Refund refund) {
        return refund != null && refund.getRefundType() != null && refund.getRefundType() == 3
                && refund.getDiffDirection() != null
                && refund.getDiffDirection() == DIRECTION_COLLECT
                && refund.getDiffAmount() != null && refund.getDiffAmount().signum() > 0;
    }

    private void requireWaitDiffPay(Refund refund) {
        if (refund.getRefundType() == null || refund.getRefundType() != 3) {
            throw new BizException("只有换货单才需要补款");
        }
        if (RefundStatus.of(refund.getStatus()) != RefundStatus.WAIT_DIFF_PAY) {
            throw new BizException("当前售后单不在待补款状态");
        }
        Integer direction = refund.getDiffDirection();
        if (direction == null || direction != DIRECTION_COLLECT
                || refund.getDiffAmount() == null || refund.getDiffAmount().signum() <= 0) {
            throw new BizException("该售后单没有待补收的差价");
        }
    }

    private Refund requireOwned(Long userId, Long refundId) {
        Refund refund = refundMapper.selectById(refundId);
        if (refund == null || !refund.getUserId().equals(userId)) {
            throw new BizException("售后单不存在");
        }
        return refund;
    }
}
