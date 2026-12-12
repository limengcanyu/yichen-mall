package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.dto.OrderCreateRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 订单服务：下单（锁定库存）、支付、取消、发货、确认收货、超时关闭。
 */
@Service
public class OrderService {

    private static final long DEFAULT_TENANT_ID = 0L;
    private static final DateTimeFormatter ORDER_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Random ORDER_NO_RANDOM = new Random();

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final CartService cartService;

    public OrderService(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                        SkuMapper skuMapper, SpuMapper spuMapper, CartService cartService) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.cartService = cartService;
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
        List<OrderItem> items = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Long skuId : skuIds) {
            int quantity = cartService.getQuantity(userId, skuId);
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                throw new BizException("商品不存在或已下架：" + skuId);
            }
            if (skuMapper.lockStock(skuId, quantity) == 0) {
                throw new BizException("库存不足：" + sku.getName());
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
        order.setOrderNo(generateOrderNo());
        order.setUserId(userId);
        order.setTotalAmount(totalAmount);
        order.setPayAmount(totalAmount);
        order.setStatus(OrderStatus.UNPAID.getCode());
        order.setRemark(request.getRemark());
        order.setReceiverName(trimToNull(request.getReceiverName()));
        order.setReceiverPhone(trimToNull(request.getReceiverPhone()));
        order.setReceiverAddress(trimToNull(request.getReceiverAddress()));
        order.setTenantId(DEFAULT_TENANT_ID);
        orderMapper.insert(order);

        for (OrderItem item : items) {
            item.setOrderId(order.getId());
            item.setTenantId(DEFAULT_TENANT_ID);
            orderItemMapper.insert(item);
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
        cancelOrder(requireOwnedOrder(userId, orderId));
    }

    /** 管理端取消订单：不校验买家归属。含状态变更 + 库存回补，需事务保证原子性。 */
    @Transactional
    public void adminCancel(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        cancelOrder(order);
    }

    private void cancelOrder(Order order) {
        OrderStatus.of(order.getStatus()).checkTransitTo(OrderStatus.CANCELLED);
        order.setStatus(OrderStatus.CANCELLED.getCode());
        order.setCancelTime(LocalDateTime.now());
        orderMapper.updateById(order);
        replenish(listItems(order.getId()));
    }

    /**
     * 确认收货：已发货 → 已完成。
     */
    public void confirm(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        OrderStatus.of(order.getStatus()).checkTransitTo(OrderStatus.COMPLETED);
        order.setStatus(OrderStatus.COMPLETED.getCode());
        orderMapper.updateById(order);
    }

    /**
     * 管理端发货：已支付 → 已发货。
     */
    public void ship(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException("订单不存在");
        }
        OrderStatus.of(order.getStatus()).checkTransitTo(OrderStatus.SHIPPED);
        order.setStatus(OrderStatus.SHIPPED.getCode());
        orderMapper.updateById(order);
    }

    /**
     * 超时关闭：待支付且超时的订单批量取消并回补库存（定时任务调用）。
     */
    @Transactional
    public int cancelTimeoutOrders(int timeoutMinutes) {
        List<Order> timeoutOrders = orderMapper.selectList(new LambdaQueryWrapper<Order>()
                .eq(Order::getStatus, OrderStatus.UNPAID.getCode())
                .lt(Order::getCreatedAt, LocalDateTime.now().minusMinutes(timeoutMinutes)));
        for (Order order : timeoutOrders) {
            OrderStatus.of(order.getStatus()).checkTransitTo(OrderStatus.CANCELLED);
            order.setStatus(OrderStatus.CANCELLED.getCode());
            order.setCancelTime(LocalDateTime.now());
            orderMapper.updateById(order);
            replenish(listItems(order.getId()));
        }
        return timeoutOrders.size();
    }

    public PageResult<Map<String, Object>> page(Long userId, long pageNo, long pageSize, Integer status) {
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(Order::getUserId, userId)
                .eq(status != null, Order::getStatus, status)
                .orderByDesc(Order::getId);
        Page<Order> page = orderMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 管理端订单列表：全量，不按 userId 过滤，覆盖游客（负数）与会员订单。 */
    public PageResult<Map<String, Object>> adminPage(long pageNo, long pageSize, Integer status) {
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(status != null, Order::getStatus, status)
                .orderByDesc(Order::getId);
        Page<Order> page = orderMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap).toList();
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
        result.put("items", items.stream().map(it -> {
            Map<String, Object> map = itemToMap(it);
            Spu spu = spuMap.get(it.getSpuId());
            map.put("mainImage", spu == null ? null : spu.getMainImage());
            map.put("spuName", spu == null ? null : spu.getName());
            return map;
        }).toList());
        return result;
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

    private void replenish(List<OrderItem> items) {
        for (OrderItem item : items) {
            skuMapper.unlockReplenish(item.getSkuId(), item.getQuantity());
        }
    }

    private String generateOrderNo() {
        return "Y" + LocalDateTime.now().format(ORDER_NO_FMT)
                + String.format("%04d", ORDER_NO_RANDOM.nextInt(10000));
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
