package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.product.service.StockLogService;
import com.yichen.mall.trade.dto.OrderCreateRequest;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.AfterSaleWindow;
import com.yichen.mall.trade.support.OrderNoGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 订单服务：下单（锁定库存）、支付、取消、发货、确认收货、超时关闭。
 */
@Service
public class OrderService {

    private static final long DEFAULT_TENANT_ID = 0L;
    /** 订单号并发碰撞时的最大重试次数（跨实例同毫秒生成的兜底）。 */
    private static final int ORDER_NO_MAX_RETRY = 3;
    /** 单次结算的商品种类上限，防止超长事务与大批量行锁。 */
    private static final int MAX_SETTLE_SKUS = 100;
    private static final long DEFAULT_PAGE_SIZE = 10L;
    /** 超时关单每轮最多处理条数，避免积压时一个长事务锁太多行 */
    private static final int TIMEOUT_BATCH_SIZE = 200;
    /** 自动确认每轮最多处理条数，与超时关单同策略 */
    private static final int AUTO_CONFIRM_BATCH_SIZE = 200;

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final CartService cartService;
    private final StockLogService stockLogService;
    private final RefundMapper refundMapper;
    private final AfterSaleWindow afterSaleWindow;
    /** 发货后自动确认收货天数：<=0 关闭自动确认 */
    private final int autoConfirmDays;

    public OrderService(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                        SkuMapper skuMapper, SpuMapper spuMapper, CartService cartService,
                        StockLogService stockLogService, RefundMapper refundMapper,
                        AfterSaleWindow afterSaleWindow,
                        @Value("${yichen.mall.order.auto-confirm-days:10}") int autoConfirmDays) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.cartService = cartService;
        this.stockLogService = stockLogService;
        this.refundMapper = refundMapper;
        this.afterSaleWindow = afterSaleWindow;
        this.autoConfirmDays = autoConfirmDays;
    }

    /**
     * 购物车结算下单：校验并锁定库存 → 生成待支付订单 → 移除已购购物项。
     */
    @Transactional
    public Map<String, Object> create(Long userId, OrderCreateRequest request) {
        List<Long> skuIds = request.getSkuIds();
        if (new HashSet<>(skuIds).size() < skuIds.size()) {
            throw new BizException("结算商品不能重复");
        }
        if (skuIds.size() > MAX_SETTLE_SKUS) {
            throw new BizException("一次最多结算 " + MAX_SETTLE_SKUS + " 种商品");
        }
        if (skuIds.stream().anyMatch(Objects::isNull)) {
            throw new BizException("结算商品不能包含空值");
        }
        List<OrderItem> items = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        // 按 skuId 升序加锁：两个请求买同一批 SKU 时加锁顺序一致，不会互相等待成环
        List<Long> lockOrder = new ArrayList<>(skuIds);
        lockOrder.sort(Long::compareTo);
        for (Long skuId : lockOrder) {
            int quantity = cartService.getQuantity(userId, skuId);
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                throw new BizException("商品不存在或已下架：" + skuId);
            }
            if (skuMapper.lockStock(skuId, quantity) == 0) {
                // 余量取自上面的 SKU 快照，仅作提示；真实判定由条件 UPDATE 决定（并发下可能偏大）
                throw new BizException("库存不足：「" + sku.getName() + "」仅剩 " + sku.getStock() + " 件");
            }
            OrderItem item = new OrderItem();
            item.setSkuId(skuId);
            item.setSpuId(sku.getSpuId());
            item.setSkuName(sku.getName());
            item.setSkuPrice(sku.getPrice());
            item.setQuantity(quantity);
            item.setTotalAmount(sku.getPrice().multiply(BigDecimal.valueOf(quantity)));
            items.add(item);
            totalAmount = totalAmount.add(item.getTotalAmount());
        }

        Order order = new Order();
        order.setUserId(userId);
        order.setTotalAmount(totalAmount);
        order.setPayAmount(totalAmount);
        order.setStatus(OrderStatus.UNPAID.getCode());
        order.setRemark(request.getRemark());
        order.setReceiverName(trimToNull(request.getReceiverName()));
        order.setReceiverPhone(trimToNull(request.getReceiverPhone()));
        order.setReceiverAddress(trimToNull(request.getReceiverAddress()));
        order.setTenantId(DEFAULT_TENANT_ID);
        insertOrder(order);

        for (OrderItem item : items) {
            item.setOrderId(order.getId());
            item.setTenantId(DEFAULT_TENANT_ID);
            orderItemMapper.insert(item);
            stockLogService.record(item.getSkuId(), StockLogType.LOCK, -item.getQuantity(),
                    item.getQuantity(), order.getOrderNo(), "user:" + userId, "下单锁定库存");
        }
        cartService.removeItems(userId, skuIds);

        Map<String, Object> result = new HashMap<>();
        result.put("orderId", order.getId());
        result.put("orderNo", order.getOrderNo());
        result.put("payAmount", order.getPayAmount());
        result.put("status", OrderStatus.UNPAID.getCode());
        return result;
    }

    /**
     * 用户取消：待支付 → 已取消，回补库存。
     * 支付相关流转已迁移至 yichen-mall-payment 的 PaymentService（M3 支付域）。
     */
    @Transactional
    public void cancel(Long userId, Long orderId) {
        cancelOrder(requireOwnedOrder(userId, orderId), "user:" + userId);
    }

    /** 管理端取消订单：不校验买家归属。含状态变更 + 库存回补，需事务保证原子性。 */
    @Transactional
    public void adminCancel(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        cancelOrder(order, "admin");
    }

    /**
     * 取消订单：先按内存状态快速失败给出准确提示，再以条件更新抢流转权。
     * 条件更新失败说明状态已被支付/其它请求改变，此时绝不能回补库存。
     */
    private void cancelOrder(Order order, String operator) {
        OrderStatus current = OrderStatus.of(order.getStatus());
        current.checkTransitTo(OrderStatus.CANCELLED);
        int updated = orderMapper.transitStatus(order.getId(), current.getCode(),
                OrderStatus.CANCELLED.getCode(), null, LocalDateTime.now());
        if (updated == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
        replenish(order, listItems(order.getId()), operator);
    }

    /**
     * 确认收货：已发货 → 已完成。
     */
    public void confirm(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        OrderStatus current = OrderStatus.of(order.getStatus());
        current.checkTransitTo(OrderStatus.COMPLETED);
        if (orderMapper.confirmReceipt(order.getId(), current.getCode(),
                OrderStatus.COMPLETED.getCode(), LocalDateTime.now()) == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
    }

    /**
     * 管理端发货：已支付 → 已发货，同时登记承运商与运单号。
     *
     * <p>物流信息与状态、发货时间放在同一条条件 UPDATE 里，避免出现「已发货但查不到单号」
     * 的订单；单号去空格并转大写，与承运商一起落 {@code oms_order}。
     */
    public void ship(Long orderId, ShipRequest request) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        String company = trimToNull(request == null ? null : request.getCompany());
        if (company == null) {
            throw new BizException("请填写快递公司");
        }
        if (company.length() > 32) {
            throw new BizException("快递公司名称过长");
        }
        String shipNo = trimToNull(request.getTrackingNo());
        if (shipNo == null) {
            throw new BizException("请填写运单号");
        }
        shipNo = shipNo.replaceAll("\\s+", "").toUpperCase();
        if (shipNo.length() < 4 || shipNo.length() > 64) {
            throw new BizException("运单号长度需在 4–64 位之间");
        }
        if (!shipNo.matches("[A-Z0-9-]+")) {
            throw new BizException("运单号只能包含字母、数字与短横线");
        }
        OrderStatus current = OrderStatus.of(order.getStatus());
        current.checkTransitTo(OrderStatus.SHIPPED);
        if (orderMapper.shipOrder(order.getId(), current.getCode(),
                OrderStatus.SHIPPED.getCode(), LocalDateTime.now(), company, shipNo) == 0) {
            throw new BizException("订单状态已变更，请刷新后重试");
        }
    }

    /**
     * 自动确认收货：已发货且发货满 {@code autoConfirmDays} 天仍未确认的订单批量转「已完成」。
     *
     * <p>与超时关单同一套路：不信任查询快照，以条件更新的受影响行数为准。
     * 命中才写入 {@code finish_time}，与买家手动确认并发时只有一次生效，
     * 售后期限也不会被重复计时。
     *
     * @param days 发货后多少天自动确认；{@code <=0} 表示关闭
     * @return 实际自动确认的订单数
     */
    @Transactional
    public int autoConfirmShippedOrders(int days) {
        if (days <= 0) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusDays(days);
        List<Order> candidates = orderMapper.selectShippedBefore(
                OrderStatus.SHIPPED.getCode(), cutoff, AUTO_CONFIRM_BATCH_SIZE);
        int confirmed = 0;
        for (Order order : candidates) {
            int updated = orderMapper.autoConfirm(order.getId(), OrderStatus.SHIPPED.getCode(),
                    OrderStatus.COMPLETED.getCode(), cutoff, now);
            if (updated > 0) {
                confirmed++;
            }
        }
        return confirmed;
    }

    /**
     * 超时关闭：待支付且超时的订单批量取消并回补库存（定时任务调用）。
     *
     * <p>不信任查询时的状态快照：与支付确认、用户取消并发时，以条件更新的
     * 受影响行数为准。只有真正把订单从「待支付」改为「已取消」的那次执行才回补库存，
     * 多实例同时跑本任务也不会重复回补。
     *
     * @return 实际关闭的订单数（不包括因状态变化而跳过的）
     */
    @Transactional
    public int cancelTimeoutOrders(int timeoutMinutes) {
        List<Order> timeoutOrders = orderMapper.selectList(new LambdaQueryWrapper<Order>()
                .eq(Order::getStatus, OrderStatus.UNPAID.getCode())
                .lt(Order::getCreatedAt, LocalDateTime.now().minusMinutes(timeoutMinutes))
                .orderByAsc(Order::getId)
                .last("LIMIT " + TIMEOUT_BATCH_SIZE));
        int cancelled = 0;
        for (Order order : timeoutOrders) {
            int updated = orderMapper.transitStatus(order.getId(), OrderStatus.UNPAID.getCode(),
                    OrderStatus.CANCELLED.getCode(), null, LocalDateTime.now());
            if (updated == 0) {
                continue; // 已被支付或人工取消：跳过，不重复回补
            }
            replenish(order, listItems(order.getId()), "system:timeout");
            cancelled++;
        }
        return cancelled;
    }

    /**
     * 买家订单分页。
     *
     * <p>{@code afterSale=true} 时只返回有售后记录（任意状态）的订单：部分退款不改订单状态，
     * 光按 status=5/6 过滤会把「退了一件、订单仍是待发货」的订单漏掉。
     */
    public PageResult<Map<String, Object>> page(Long userId, long pageNo, long pageSize, Integer status,
                                                boolean afterSale) {
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(Order::getUserId, userId)
                .eq(status != null, Order::getStatus, status)
                .orderByDesc(Order::getId);
        if (afterSale) {
            List<Long> orderIds = refundMapper.listOrderIdsByUser(userId);
            if (orderIds.isEmpty()) {
                return PageResult.empty();
            }
            wrapper.in(Order::getId, orderIds);
        }
        Page<Order> page = orderMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap)
                .collect(Collectors.toList());
        decorateAfterSale(records);
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 列表页补售后聚合字段（一次批量查，不做逐单 N+1）：
     * {@code afterSaleInProgress} 是否有进行中售后、{@code afterSaleStatus} 最近一条售后状态、
     * {@code afterSaleQuantity} 累计售后件数（管理端「售后 N 件」标签用）。
     */
    private void decorateAfterSale(List<Map<String, Object>> records) {
        if (records.isEmpty()) {
            return;
        }
        List<Long> orderIds = records.stream().map(row -> (Long) row.get("id")).toList();
        Map<Long, List<Refund>> byOrder = refundMapper.listByOrderIds(orderIds).stream()
                .collect(Collectors.groupingBy(Refund::getOrderId));
        for (Map<String, Object> row : records) {
            List<Refund> refunds = byOrder.getOrDefault((Long) row.get("id"), List.of());
            boolean inProgress = refunds.stream()
                    .anyMatch(refund -> RefundStatus.of(refund.getStatus()).inProgress());
            int quantity = refunds.stream()
                    .map(Refund::getQuantityTotal)
                    .filter(Objects::nonNull)
                    .mapToInt(Integer::intValue)
                    .sum();
            row.put("afterSaleInProgress", inProgress);
            row.put("afterSaleStatus", refunds.isEmpty() ? null : refunds.get(0).getStatus());
            row.put("afterSaleQuantity", quantity);
            row.put("afterSaleCount", refunds.size());
        }
    }

    /** 管理端订单列表：全量，不按 userId 过滤，覆盖游客（负数）与会员订单。 */
    public PageResult<Map<String, Object>> adminPage(long pageNo, long pageSize, Integer status,
                                                     String orderNo) {
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(status != null, Order::getStatus, status)
                .like(orderNo != null && !orderNo.isBlank(), Order::getOrderNo, orderNo)
                .orderByDesc(Order::getId);
        Page<Order> page = orderMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap)
                .collect(Collectors.toList());
        decorateAfterSale(records);
        return PageResult.of(page.getTotal(), records);
    }

    public Map<String, Object> detail(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        return decorateDetail(order);
    }

    /** 管理端订单详情：不校验归属，任意订单均可查看。 */
    public Map<String, Object> adminDetail(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        return decorateDetail(order);
    }

    /** 组装订单详情（明细 + 商品快照），供买家端与管理端共用。 */
    private Map<String, Object> decorateDetail(Order order) {
        Long orderId = order.getId();
        Map<String, Object> result = toMap(order);
        List<OrderItem> items = listItems(orderId);
        Map<Long, Spu> spuMap = loadSpus(items.stream().map(OrderItem::getSpuId).distinct().toList());
        decorateAfterSale(List.of(result));
        decorateAfterSaleWindow(result, order);
        decorateAutoConfirm(result, order);
        result.put("items", items.stream().map(it -> {
            Map<String, Object> map = itemToMap(it);
            Spu spu = spuMap.get(it.getSpuId());
            map.put("mainImage", spu == null ? null : spu.getMainImage());
            map.put("spuName", spu == null ? null : spu.getName());
            return map;
        }).toList());
        return result;
    }

    /** 售后期限：截止时间、剩余天数与是否超期；无期限时三者为 null/false。 */
    private void decorateAfterSaleWindow(Map<String, Object> result, Order order) {
        LocalDateTime now = LocalDateTime.now();
        result.put("finishTime", order.getFinishTime());
        result.put("afterSaleWindowDays", afterSaleWindow.getWindowDays());
        result.put("afterSaleDeadline", afterSaleWindow.deadline(order));
        result.put("afterSaleDaysLeft", afterSaleWindow.daysLeft(order, now));
        result.put("afterSaleExpired", afterSaleWindow.expired(order, now));
    }

    /** 自动确认收货：配置天数与预计自动确认时刻；仅「已发货」且开启时给出时刻。 */
    private void decorateAutoConfirm(Map<String, Object> result, Order order) {
        result.put("autoConfirmDays", Math.max(autoConfirmDays, 0));
        LocalDateTime autoConfirmAt = null;
        if (autoConfirmDays > 0
                && Objects.equals(order.getStatus(), OrderStatus.SHIPPED.getCode())
                && order.getShipTime() != null) {
            autoConfirmAt = order.getShipTime().plusDays(autoConfirmDays);
        }
        result.put("autoConfirmAt", autoConfirmAt);
    }

    private Map<Long, Spu> loadSpus(List<Long> spuIds) {
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        return spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, Function.identity(), (a, b) -> a));
    }

    private Order requireOwnedOrder(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BizException("订单不存在");
        }
        return order;
    }

    private List<OrderItem> listItems(Long orderId) {
        return orderItemMapper.selectList(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getOrderId, orderId));
    }

    private void replenish(Order order, List<OrderItem> items, String operator) {
        for (OrderItem item : items) {
            if (skuMapper.unlockReplenish(item.getSkuId(), item.getQuantity()) > 0) {
                stockLogService.record(item.getSkuId(), StockLogType.RELEASE, item.getQuantity(),
                        -item.getQuantity(), order.getOrderNo(), operator, "取消/超时回补库存");
            }
        }
    }

    /**
     * 插入订单，订单号碰撞时换号重试。唯一键 `uk_order_no` 命中说明
     * 另一个实例在同一毫秒生成了相同序号，重试即可；超过上限按业务失败处理。
     */
    private void insertOrder(Order order) {
        for (int attempt = 1; attempt <= ORDER_NO_MAX_RETRY; attempt++) {
            order.setOrderNo(OrderNoGenerator.next());
            try {
                orderMapper.insert(order);
                return;
            } catch (DuplicateKeyException e) {
                if (attempt == ORDER_NO_MAX_RETRY) {
                    throw new BizException("订单创建失败，请稍后重试");
                }
                order.setId(null);
            }
        }
    }

    private Map<String, Object> toMap(Order order) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", order.getId());
        map.put("orderNo", order.getOrderNo());
        map.put("totalAmount", order.getTotalAmount());
        map.put("payAmount", order.getPayAmount());
        map.put("receiverName", order.getReceiverName());
        map.put("receiverPhone", order.getReceiverPhone());
        map.put("receiverAddress", order.getReceiverAddress());
        map.put("status", order.getStatus());
        map.put("remark", order.getRemark());
        map.put("payTime", order.getPayTime());
        map.put("cancelTime", order.getCancelTime());
        map.put("finishTime", order.getFinishTime());
        map.put("shipTime", order.getShipTime());
        map.put("shipCompany", order.getShipCompany());
        map.put("shipNo", order.getShipNo());
        map.put("createdAt", order.getCreatedAt());
        return map;
    }

    /** 空串归一为 null，避免订单里存空收货信息。 */
    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Map<String, Object> itemToMap(OrderItem item) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", item.getId());
        map.put("skuId", item.getSkuId());
        map.put("spuId", item.getSpuId());
        map.put("skuName", item.getSkuName());
        map.put("skuPrice", item.getSkuPrice());
        map.put("quantity", item.getQuantity());
        map.put("totalAmount", item.getTotalAmount());
        return map;
    }
}
