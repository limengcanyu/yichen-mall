package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.dto.RefundApplyRequest;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 售后退款服务：整单退款的最小闭环。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>退款金额恒等于订单实付金额，服务端取值，不接受前端传入；</li>
 *   <li>订单与退款单的状态流转一律走带 fromStatus 的条件更新，0 行即失败回滚；</li>
 *   <li>同意退款时先抢退款单状态再调渠道：渠道失败抛异常回滚，绝不留下「钱退了但单据没变」。</li>
 * </ol>
 *
 * <p>回补库存只加可用库存（锁定库存在支付时已释放），并写一条 {@link StockLogType#REFUND} 流水；
 * 商品销量 {@code sold_count} 不回退，与取消/超时保持同一口径。
 */
@Service
public class RefundService {

    private static final long DEFAULT_TENANT_ID = 0L;
    private static final long DEFAULT_PAGE_SIZE = 10L;
    private static final int REFUND_NO_MAX_RETRY = 3;
    private static final int REFUND_NO_RANDOM_BOUND = 1000000;
    private static final DateTimeFormatter REFUND_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Random REFUND_NO_RANDOM = new Random();

    private final RefundMapper refundMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final StockLogService stockLogService;
    private final ObjectProvider<RefundGateway> refundGatewayProvider;

    public RefundService(RefundMapper refundMapper, OrderMapper orderMapper,
                         OrderItemMapper orderItemMapper, SkuMapper skuMapper,
                         StockLogService stockLogService,
                         ObjectProvider<RefundGateway> refundGatewayProvider) {
        this.refundMapper = refundMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
        this.stockLogService = stockLogService;
        this.refundGatewayProvider = refundGatewayProvider;
    }

    /**
     * 买家申请整单退款：锁订单行 → 校验归属与状态 → 落退款单 → 订单转「退款中」。
     *
     * <p>先锁订单行是关键：同一订单并发的两次申请会在这里串行化，
     * 后到的那次看到「已有待审核单」被拒，不会生成两张退款单。
     */
    @Transactional
    public Map<String, Object> apply(Long userId, Long orderId, RefundApplyRequest request) {
        Order order = orderMapper.selectByIdForUpdate(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        OrderStatus current = OrderStatus.of(order.getStatus());
        if (current == OrderStatus.REFUNDING) {
            throw new BizException("该订单已有待审核的退款申请");
        }
        if (!current.refundable()) {
            throw new BizException("当前订单状态不支持退款");
        }
        if (refundMapper.selectPendingByOrderId(orderId) != null) {
            throw new BizException("该订单已有待审核的退款申请");
        }

        Refund refund = new Refund();
        refund.setTenantId(DEFAULT_TENANT_ID);
        refund.setOrderId(order.getId());
        refund.setOrderNo(order.getOrderNo());
        refund.setUserId(userId);
        refund.setAmount(order.getPayAmount() == null ? BigDecimal.ZERO : order.getPayAmount());
        refund.setReason(request.getReason());
        refund.setDescription(trimToNull(request.getDescription()));
        refund.setStatus(RefundStatus.PENDING.getCode());
        refund.setOrderStatusBefore(current.getCode());
        refund.setApplyTime(LocalDateTime.now());
        insertRefund(refund);

        int updated = orderMapper.transitStatus(order.getId(), current.getCode(),
                OrderStatus.REFUNDING.getCode(), null, null);
        if (updated == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
        return toMap(refund);
    }

    /** 买家查订单退款单：最近一条，没有则返回 null。 */
    public Map<String, Object> detailByOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        Refund refund = refundMapper.selectLatestByOrderId(orderId);
        return refund == null ? null : toMap(refund);
    }

    /** 买家撤销待审核退款：退款单 → 已撤销，订单回退到申请前状态。 */
    @Transactional
    public void cancel(Long userId, Long refundId) {
        Refund refund = requirePendingRefund(refundId);
        if (!refund.getUserId().equals(userId)) {
            throw new BizException("退款单不存在");
        }
        changeStatus(refund, RefundStatus.CANCELLED, null, "user:" + userId, null, null);
        rollbackOrder(refund);
    }

    /** 管理端分页：可按状态与订单号过滤，按 id 倒序。 */
    public PageResult<Map<String, Object>> adminPage(Integer status, String orderNo,
                                                     long pageNo, long pageSize) {
        LambdaQueryWrapper<Refund> wrapper = new LambdaQueryWrapper<Refund>()
                .eq(status != null, Refund::getStatus, status)
                .like(orderNo != null && !orderNo.isBlank(), Refund::getOrderNo, orderNo)
                .orderByDesc(Refund::getId);
        Page<Refund> page = refundMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 同意退款：抢退款单状态 → 调渠道退款 → 回补库存 → 订单转「已退款」。
     *
     * <p>顺序刻意是「先抢状态、再调渠道」：渠道失败时异常把整笔事务回滚，
     * 退款单仍是待审核，可以重试；反过来「先退款再改状态」一旦状态更新失败就退不回来了。
     * 真实渠道按 refundNo 幂等，重复退款由渠道侧兜底。
     */
    @Transactional
    public void approve(Long refundId, String operator) {
        Refund refund = requirePendingRefund(refundId);
        Order order = orderMapper.selectById(refund.getOrderId());
        if (order == null) {
            throw new BizException("订单不存在");
        }
        if (OrderStatus.of(order.getStatus()) != OrderStatus.REFUNDING) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
        if (!changeStatus(refund, RefundStatus.REFUNDED, null, operator,
                LocalDateTime.now(), LocalDateTime.now())) {
            throw new BizException("退款单状态已变更，请刷新后重试");
        }
        RefundGateway gateway = refundGatewayProvider.getIfAvailable();
        if (gateway == null) {
            throw new BizException("退款渠道未就绪");
        }
        RefundGateway.RefundResult result = gateway.refund(order.getId(), refund.getRefundNo(),
                refund.getAmount());
        refundMapper.updateChannelInfo(refundId, result.channel(), result.refundNo());
        replenish(order, operator);
        int orderUpdated = orderMapper.transitStatus(order.getId(), OrderStatus.REFUNDING.getCode(),
                OrderStatus.REFUNDED.getCode(), null, null);
        if (orderUpdated == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
    }

    /** 拒绝退款：填写理由，退款单 → 已拒绝，订单回退到申请前状态。 */
    @Transactional
    public void reject(Long refundId, RefundRejectRequest request, String operator) {
        Refund refund = requirePendingRefund(refundId);
        if (!changeStatus(refund, RefundStatus.REJECTED, request.getRejectReason(), operator,
                LocalDateTime.now(), null)) {
            throw new BizException("退款单状态已变更，请刷新后重试");
        }
        rollbackOrder(refund);
    }

    private Refund requirePendingRefund(Long refundId) {
        Refund refund = refundMapper.selectById(refundId);
        if (refund == null) {
            throw new BizException("退款单不存在");
        }
        if (!RefundStatus.of(refund.getStatus()).pending()) {
            throw new BizException("退款单已处理，请刷新后重试");
        }
        return refund;
    }

    /** 条件更新退款单状态，返回是否抢到流转权。 */
    private boolean changeStatus(Refund refund, RefundStatus target, String rejectReason,
                                 String operator, LocalDateTime auditTime, LocalDateTime refundTime) {
        return refundMapper.transitStatus(refund.getId(), RefundStatus.PENDING.getCode(),
                target.getCode(), rejectReason, operator, auditTime, refundTime, null, null) > 0;
    }

    /** 拒绝/撤销后把订单退回申请前的状态；回退失败说明订单被别处改过，抛异常整体回滚。 */
    private void rollbackOrder(Refund refund) {
        OrderStatus before = OrderStatus.of(refund.getOrderStatusBefore());
        int updated = orderMapper.transitStatus(refund.getOrderId(), OrderStatus.REFUNDING.getCode(),
                before.getCode(), null, null);
        if (updated == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
    }

    /** 退款成功回补可用库存：只加 stock，锁定库存在支付时已释放。 */
    private void replenish(Order order, String operator) {
        List<OrderItem> items = orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getOrderId, order.getId()));
        for (OrderItem item : items) {
            if (skuMapper.adjustStock(item.getSkuId(), item.getQuantity()) > 0) {
                stockLogService.record(item.getSkuId(), StockLogType.REFUND, item.getQuantity(),
                        0, order.getOrderNo(), operator, "退款回补库存");
            }
        }
    }

    /**
     * 插入退款单，单号碰撞时换号重试（与订单号同款处理）。
     */
    private void insertRefund(Refund refund) {
        for (int attempt = 1; attempt <= REFUND_NO_MAX_RETRY; attempt++) {
            refund.setRefundNo("RF" + LocalDateTime.now().format(REFUND_NO_FMT)
                    + String.format("%06d", REFUND_NO_RANDOM.nextInt(REFUND_NO_RANDOM_BOUND)));
            try {
                refundMapper.insert(refund);
                return;
            } catch (DuplicateKeyException e) {
                if (attempt == REFUND_NO_MAX_RETRY) {
                    throw new BizException("退款申请提交失败，请稍后重试");
                }
                refund.setId(null);
            }
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, Object> toMap(Refund refund) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", refund.getId());
        map.put("refundNo", refund.getRefundNo());
        map.put("orderId", refund.getOrderId());
        map.put("orderNo", refund.getOrderNo());
        map.put("userId", refund.getUserId());
        map.put("amount", refund.getAmount());
        map.put("reason", refund.getReason());
        map.put("description", refund.getDescription());
        map.put("status", refund.getStatus());
        map.put("statusLabel", RefundStatus.of(refund.getStatus()).getLabel());
        map.put("orderStatusBefore", refund.getOrderStatusBefore());
        map.put("rejectReason", refund.getRejectReason());
        map.put("channel", refund.getChannel());
        map.put("channelRefundNo", refund.getChannelRefundNo());
        map.put("applyTime", refund.getApplyTime());
        map.put("auditTime", refund.getAuditTime());
        map.put("refundTime", refund.getRefundTime());
        map.put("operator", refund.getOperator());
        return map;
    }
}
