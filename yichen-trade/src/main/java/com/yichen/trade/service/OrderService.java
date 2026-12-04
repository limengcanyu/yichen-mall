package com.yichen.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.common.api.PageResult;
import com.yichen.common.exception.BizException;
import com.yichen.product.entity.Sku;
import com.yichen.product.mapper.SkuMapper;
import com.yichen.trade.dto.OrderCreateRequest;
import com.yichen.trade.entity.Order;
import com.yichen.trade.entity.OrderItem;
import com.yichen.trade.enums.OrderStatus;
import com.yichen.trade.mapper.OrderItemMapper;
import com.yichen.trade.mapper.OrderMapper;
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
import java.util.Set;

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
    private final CartService cartService;

    public OrderService(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                        SkuMapper skuMapper, CartService cartService) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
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
     * 模拟支付：待支付 → 已支付，锁定库存转正式扣减。
     */
    @Transactional
    public void pay(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        OrderStatus.of(order.getStatus()).checkTransitTo(OrderStatus.PAID);
        order.setStatus(OrderStatus.PAID.getCode());
        order.setPayTime(LocalDateTime.now());
        orderMapper.updateById(order);
        for (OrderItem item : listItems(orderId)) {
            skuMapper.confirmDeduct(item.getSkuId(), item.getQuantity());
        }
    }

    /**
     * 用户取消：待支付 → 已取消，回补库存。
     */
    @Transactional
    public void cancel(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        OrderStatus.of(order.getStatus()).checkTransitTo(OrderStatus.CANCELLED);
        order.setStatus(OrderStatus.CANCELLED.getCode());
        order.setCancelTime(LocalDateTime.now());
        orderMapper.updateById(order);
        replenish(listItems(orderId));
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

    public Map<String, Object> detail(Long userId, Long orderId) {
        Order order = requireOwnedOrder(userId, orderId);
        Map<String, Object> result = toMap(order);
        result.put("items", listItems(orderId).stream().map(this::itemToMap).toList());
        return result;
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
        map.put("status", order.getStatus());
        map.put("remark", order.getRemark());
        map.put("payTime", order.getPayTime());
        map.put("cancelTime", order.getCancelTime());
        map.put("createdAt", order.getCreatedAt());
        return map;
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
