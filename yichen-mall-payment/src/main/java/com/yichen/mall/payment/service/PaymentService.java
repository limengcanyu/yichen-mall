package com.yichen.mall.payment.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.NoticeTemplates;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.payment.channel.PaymentChannel;
import com.yichen.mall.payment.channel.PaymentNotify;
import com.yichen.mall.payment.entity.PayRecord;
import com.yichen.mall.payment.enums.PayChannelType;
import com.yichen.mall.payment.enums.PayRecordStatus;
import com.yichen.mall.payment.mapper.PayRecordMapper;
import com.yichen.mall.payment.spi.PayAccountResolver;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.service.PointService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 支付服务：创建支付单 → 渠道预下单 → 回调/确认 → 驱动订单状态机与库存扣减。
 *
 * <p>支付记录独立于订单存在：一次支付请求一条记录，支持幂等确认
 * （重复回调直接返回成功，不重复扣库存）。
 */
@Service
public class PaymentService {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentService.class);
    private static final DateTimeFormatter PAY_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** 单号末 4 位：秒内自增（不用随机数——4 位随机在同一秒多单时按生日悖论撞号，见 generatePayNo 注释） */
    private static final int PAY_NO_SEQ_MOD = 10000;
    /** pay_no 撞号（跨租户也唯一）时重新取号的上限，超出按原异常抛出 */
    private static final int PAY_NO_MAX_RETRY = 5;
    private final AtomicInteger payNoSeq = new AtomicInteger();

    private final PayRecordMapper payRecordMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final StockLogService stockLogService;
    private final PointService pointService;
    private final NotifyReplayGuard replayGuard;
    private final Map<String, PaymentChannel> channels;
    /** 回款归户解析器（M73）：server 侧实现；切片测试或未装配时为 null，只跳过归户 */
    private final ObjectProvider<PayAccountResolver> accountResolverProvider;

    private final NoticeService noticeService;

    public PaymentService(PayRecordMapper payRecordMapper, OrderMapper orderMapper,
                          OrderItemMapper orderItemMapper, SkuMapper skuMapper, SpuMapper spuMapper,
                          StockLogService stockLogService, PointService pointService,
                          NotifyReplayGuard replayGuard, List<PaymentChannel> channelList,
                          ObjectProvider<PayAccountResolver> accountResolverProvider,
                          NoticeService noticeService) {
        this.payRecordMapper = payRecordMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.stockLogService = stockLogService;
        this.pointService = pointService;
        this.replayGuard = replayGuard;
        this.channels = channelList.stream()
                .collect(Collectors.toMap(PaymentChannel::getType, Function.identity()));
        this.accountResolverProvider = accountResolverProvider;
        this.noticeService = noticeService;
    }

    /**
     * 创建支付单：校验订单归属与状态 → 落库待支付记录 → 渠道预下单返回支付参数。
     */
    @Transactional
    public Map<String, Object> createPayment(Long userId, Long orderId, String channelCode) {
        PayChannelType channelType = PayChannelType.of(channelCode);
        Order order = requireOwnedOrder(userId, orderId);
        if (order.getStatus() != OrderStatus.UNPAID.getCode()) {
            throw new BizException("订单状态不允许支付（当前状态码：" + order.getStatus() + "）");
        }
        // 锁住订单行再查待支付单：并发创建同一订单的支付单时串行执行，不会各插一张
        orderMapper.selectByIdForUpdate(orderId);
        // 同一订单已有待支付记录：复用，避免重复支付单堆积
        PayRecord record = findPendingByOrderId(orderId);
        if (record == null) {
            record = new PayRecord();
            record.setPayNo(generatePayNo());
            record.setOrderId(orderId);
            record.setOrderNo(order.getOrderNo());
            record.setUserId(userId);
            record.setChannel(channelType.getCode());
            record.setAmount(order.getPayAmount());
            record.setStatus(PayRecordStatus.PENDING.getCode());
            record.setTenantId(TenantContext.getTenantId());
            insertPayRecord(record);
        }
        return wrapPayResult(record, channels.get(channelType.getCode()).prepay(record));
    }

    /**
     * 用户侧支付确认（幂等）：仅能确认本人支付单。
     *
     * <p>与渠道回调确认彻底分开：这里的用户 ID 来自 JWT 上下文，不信任前端传参；
     * 查询支付单时加排他行锁，确认逻辑见 {@link #doConfirm(PayRecord, String)}。
     */
    @Transactional(noRollbackFor = BizException.class)
    public Map<String, Object> confirmByUser(Long userId, String payNo, String callbackBody) {
        PayRecord record = payRecordMapper.selectForUpdate(payNo);
        if (record == null) {
            throw new BizException("支付单不存在");
        }
        if (record.getUserId() == null || !record.getUserId().equals(userId)) {
            throw new BizException("无权确认该支付单");
        }
        return doConfirm(record, callbackBody);
    }

    /**
     * 渠道异步回调入口：渠道自行验签解析报文 → 校验渠道与支付单一致 → 幂等确认。
     *
     * <p>此路径不依赖用户登录态，安全性完全由渠道验签保证；
     * 用户主动确认请走 {@link #confirmByUser(Long, String, String)}。
     */
    @Transactional(noRollbackFor = BizException.class)
    public String handleNotify(String channelCode, String callbackBody) {
        PayChannelType channelType = PayChannelType.of(channelCode);
        PaymentChannel channel = channels.get(channelType.getCode());
        if (channel == null) {
            throw new BizException("不支持的支付渠道：" + channelCode);
        }
        PaymentNotify notify = channel.parseNotifyDetail(callbackBody);
        PayRecord record = payRecordMapper.selectForUpdate(notify.payNo());
        if (record == null) {
            throw new BizException("支付单不存在");
        }
        if (!channelType.getCode().equals(record.getChannel())) {
            throw new BizException("支付渠道与支付单不一致");
        }
        // 金额一致性：渠道回报金额必须与本地支付单一致，不一致绝不驱动订单状态
        BigDecimal notifyAmount = notify.amount();
        if (notifyAmount != null && record.getAmount() != null
                && record.getAmount().compareTo(notifyAmount) != 0) {
            throw new BizException("回调金额与支付单不一致");
        }
        // 已成功支付单：保留渠道重试语义，直接回 success（幂等）
        if (PayRecordStatus.of(record.getStatus()) == PayRecordStatus.SUCCESS) {
            return "success";
        }
        if (!replayGuard.firstSeen(channelType.getCode(), notify.nonce())) {
            throw new BizException("重复的支付回调");
        }
        doConfirm(record, callbackBody);
        return "success";
    }

    /**
     * 模拟支付快捷通道：一步完成「创建支付单 + 确认支付」。
     * 保留 PUT /api/orders/{id}/pay 的旧调用习惯，内部走完整支付单流程。
     */
    @Transactional
    public Map<String, Object> mockPay(Long userId, Long orderId) {
        Map<String, Object> created = createPayment(userId, orderId, PayChannelType.MOCK.getCode());
        String payNo = (String) created.get("payNo");
        return confirmByUser(userId, payNo, "{\"payNo\":\"" + payNo + "\",\"source\":\"mock-quick-pay\"}");
    }

    /**
     * 支付确认核心（幂等）：调用方必须先以排他行锁读取支付单。
     *
     * <p>并发幂等：先到者提交后，后到者以当前读看到 SUCCESS 直接走幂等分支返回，
     * 不会重复驱动订单状态机或重复扣减库存。
     *
     * <p>noRollbackFor：订单已取消时要把支付单落为「已关闭」再抛业务异常，
     * 若随事务回滚该状态就丢失了（实测踩坑：异常默认回滚整个事务）。
     */
    private Map<String, Object> doConfirm(PayRecord record, String callbackBody) {
        if (PayRecordStatus.of(record.getStatus()) == PayRecordStatus.SUCCESS) {
            return resultOf(record); // 幂等：已支付，直接返回
        }
        Order order = orderMapper.selectById(record.getOrderId());
        if (order == null) {
            throw new BizException("支付单对应的订单不存在");
        }
        // 订单已不是待支付（已取消/超时关闭）：关闭支付单，拒绝确认
        if (order.getStatus() != OrderStatus.UNPAID.getCode()) {
            closeRecord(record, callbackBody);
            throw new BizException("订单状态不允许支付，支付单已关闭");
        }

        // 先抢订单状态：条件更新失败说明超时关单/人工取消已经先到，
        // 此时支付单必须落为「已关闭」，绝不能把已取消订单改成已支付。
        LocalDateTime now = LocalDateTime.now();
        int updated = orderMapper.transitStatus(order.getId(), OrderStatus.UNPAID.getCode(),
                OrderStatus.PAID.getCode(), now, null);
        if (updated == 0) {
            closeRecord(record, callbackBody);
            throw new BizException("订单状态已变更，支付单已关闭");
        }

        record.setStatus(PayRecordStatus.SUCCESS.getCode());
        record.setPayTime(now);
        record.setCallbackBody(callbackBody);
        // 条件更新（WHERE status = 0）：0 行说明支付单已被并发推进到终态。
        // 正常路径下有行锁 + 订单抢权兜着几乎不可达，这里按幂等返回或直接报状态异常。
        if (payRecordMapper.markSuccess(record.getId(), now, callbackBody) == 0) {
            PayRecord fresh = payRecordMapper.selectById(record.getId());
            if (fresh != null && PayRecordStatus.of(fresh.getStatus()) == PayRecordStatus.SUCCESS) {
                return resultOf(fresh);
            }
            throw new IllegalStateException("支付单状态异常，无法确认支付：" + record.getPayNo());
        }

        // 回款归户（M73）：按渠道找资金账户挂到支付单上；解析不到/抛异常都只跳过，不阻断支付
        bindAccount(record);
        deductLockedStock(order);
        // 积分结算（M32）：冻结转扣减 + 按「实付 − 运费」× 等级倍率发放；内部只 warn，不影响支付结果
        pointService.settle(order);
        // 站内通知（M93）：付款成功后给买家发一条；游客（user_id 为负）在模板里自动丢弃，失败只 warn
        noticeService.publish(NoticeTemplates.paid(order.getUserId(), order.getId(),
                order.getOrderNo(), order.getPayAmount()));
        return resultOf(record);
    }

    /**
     * 回款归户（M73）：把成功支付单挂到渠道对应的资金账户上。
     *
     * <p>失败一律吞掉只 warn——归户是记账辅助，不能让「钱已经收了」的支付回滚；
     * 未归户的金额会体现在资金账户页的「未归户回款」差量里，人工可对账。
     */
    private void bindAccount(PayRecord record) {
        PayAccountResolver resolver = accountResolverProvider == null
                ? null : accountResolverProvider.getIfAvailable();
        if (resolver == null) {
            return;
        }
        try {
            PayAccountResolver.Binding binding = resolver.resolve(record.getChannel(), record.getPayTime());
            if (binding == null || binding.accountId() == null) {
                return;
            }
            payRecordMapper.bindAccount(record.getId(), binding.accountId(), binding.accountName());
            record.setAccountId(binding.accountId());
            record.setAccountName(binding.accountName());
        } catch (RuntimeException ex) {
            LOG.warn("支付单 {} 回款归户失败（渠道 {}），按未归户处理", record.getPayNo(),
                    record.getChannel(), ex);
        }
    }

    /** 支付失败/订单已失效：支付单落为已关闭（noRollbackFor 保证其不被回滚）。 */
    private void closeRecord(PayRecord record, String callbackBody) {
        // 条件更新（WHERE status = 0）：已是终态时 0 行，按幂等忽略
        payRecordMapper.markClosed(record.getId(), callbackBody);
        record.setStatus(PayRecordStatus.CLOSED.getCode());
        record.setCallbackBody(callbackBody);
    }

    /**
     * 支付成功：锁定库存转正式扣减。
     *
     * <p>扣减失败说明订单与库存账已经不一致（锁定库存不足），
     * 抛非业务异常让整个事务回滚，支付单回到待确认状态，避免「钱收了、库存没扣」。
     */
    private void deductLockedStock(Order order) {
        List<OrderItem> items = orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getOrderId, order.getId()));
        Map<Long, Integer> soldBySpu = new HashMap<>();
        for (OrderItem item : items) {
            if (skuMapper.confirmDeduct(item.getSkuId(), item.getQuantity()) == 0) {
                throw new IllegalStateException("支付确认时锁定库存不足，订单 " + order.getOrderNo()
                        + " 的 SKU " + item.getSkuId() + " 与库存账不一致，请人工核对");
            }
            stockLogService.record(item.getSkuId(), StockLogType.PAY, 0, -item.getQuantity(),
                    order.getOrderNo(), "pay:" + order.getUserId(), "支付成功扣减锁定库存");
            if (item.getSpuId() != null) {
                soldBySpu.merge(item.getSpuId(), item.getQuantity(), Integer::sum);
            }
        }
        // 销量按 SPU 聚合累加（口径 = 已付款件数，取消不回退）
        soldBySpu.forEach((spuId, qty) -> spuMapper.incrementSoldCount(spuId, qty));
    }

    /** 查询支付单详情（校验归属）。 */
    public Map<String, Object> getByPayNo(Long userId, String payNo) {
        PayRecord record = payRecordMapper.selectOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getPayNo, payNo));
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BizException("支付单不存在");
        }
        return resultOf(record);
    }

    private Order requireOwnedOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        return order;
    }

    private PayRecord findPendingByOrderId(Long orderId) {
        return payRecordMapper.selectOne(new LambdaQueryWrapper<PayRecord>()
                .eq(PayRecord::getOrderId, orderId)
                .eq(PayRecord::getStatus, PayRecordStatus.PENDING.getCode())
                .orderByDesc(PayRecord::getId)
                .last("LIMIT 1"));
    }

    private Map<String, Object> wrapPayResult(PayRecord record, Map<String, Object> payParams) {
        Map<String, Object> result = resultOf(record);
        result.put("payParams", payParams == null ? Map.of() : payParams);
        return result;
    }

    private Map<String, Object> resultOf(PayRecord record) {
        Map<String, Object> map = new HashMap<>();
        map.put("payNo", record.getPayNo());
        map.put("orderId", record.getOrderId());
        map.put("orderNo", record.getOrderNo());
        map.put("channel", record.getChannel());
        map.put("amount", record.getAmount());
        map.put("status", record.getStatus());
        map.put("payTime", record.getPayTime());
        return map;
    }

    private String generatePayNo() {
        return "P" + LocalDateTime.now().format(PAY_NO_FMT)
                + String.format("%04d", Math.floorMod(payNoSeq.incrementAndGet(), PAY_NO_SEQ_MOD));
    }

    /**
     * 落库支付单：`oms_pay_record.uk_pay_no` 是跨租户的全局唯一键。
     *
     * <p>末 4 位原用 `Random(10000)`：同一秒内 N 张单的撞号概率约 `1 - e^(-N²/2/10000)`
     * （9 张就有 0.4%），第 43 套 e2e 造 9 个会员连续下单时在 CI 上撞过
     * `Duplicate entry 'P2026…' for key 'uk_pay_no'` → 接口 500「系统繁忙」。
     * 现在改为秒内自增（单实例必不撞），并保留「撞号重新取号」兜底
     * （多实例/重启后旧进程同秒可能撞），只对 uk_pay_no 重试，其他唯一键冲突照常抛出。
     */
    private void insertPayRecord(PayRecord record) {
        for (int attempt = 0; ; attempt++) {
            try {
                payRecordMapper.insert(record);
                return;
            } catch (DuplicateKeyException e) {
                if (attempt + 1 >= PAY_NO_MAX_RETRY || !isPayNoDup(e)) {
                    throw e;
                }
                LOG.warn("支付单号 {} 已被占用，重新取号（第 {} 次）", record.getPayNo(), attempt + 1);
                record.setPayNo(generatePayNo());
            }
        }
    }

    private static boolean isPayNoDup(DuplicateKeyException e) {
        String message = e.getMessage();
        return message != null && message.contains("uk_pay_no");
    }
}
