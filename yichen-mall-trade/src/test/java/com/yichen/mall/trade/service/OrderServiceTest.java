package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.notice.NoticeMessage;
import com.yichen.mall.framework.notice.NoticeTypes;
import com.yichen.mall.framework.notice.service.NoticeService;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.dto.OrderCreateRequest;
import com.yichen.mall.trade.dto.OrderEstimateRequest;
import com.yichen.mall.trade.dto.ShipItemRequest;
import com.yichen.mall.trade.dto.ShipRequest;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.entity.OrderPackage;
import com.yichen.mall.trade.entity.OrderPackageItem;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.OrderPackageItemMapper;
import com.yichen.mall.trade.mapper.OrderPackageMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.AfterSaleWindow;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.InOrder;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

/**
 * 订单服务单测：覆盖下单锁库存、取消回补、超时关单与状态机条件更新。
 *
 * <p>重点锁定「并发下不重复回补库存」与「状态流转必须带 fromStatus 条件」两条不变量，
 * 数据库行锁/唯一键冲突属于集成行为，由 e2e 兜底。
 */
class OrderServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long ORDER_ID = 100L;

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private OrderPackageMapper orderPackageMapper;
    private OrderPackageItemMapper orderPackageItemMapper;
    private SkuMapper skuMapper;
    private SpuMapper spuMapper;
    private CartService cartService;
    private RefundMapper refundMapper;
    private AfterSaleWindow afterSaleWindow;
    private CouponService couponService;
    private FreightRuleService freightRuleService;
    private PromotionService promotionService;
    private com.yichen.mall.product.service.FlashSaleService flashSaleService;
    private PointService pointService;
    private NoticeService noticeService;
    private OrderService service;

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        orderPackageMapper = mock(OrderPackageMapper.class);
        orderPackageItemMapper = mock(OrderPackageItemMapper.class);
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(SpuMapper.class);
        cartService = mock(CartService.class);
        refundMapper = mock(RefundMapper.class);
        afterSaleWindow = new AfterSaleWindow(15);
        couponService = mock(CouponService.class);
        freightRuleService = mock(FreightRuleService.class);
        promotionService = mock(PromotionService.class);
        flashSaleService = mock(com.yichen.mall.product.service.FlashSaleService.class);
        pointService = mock(PointService.class);
        noticeService = mock(NoticeService.class);
        // 默认没有限时折扣命中：M31 之前的用例都按「SKU 原价即成交价」验证金额
        when(flashSaleService.pricesOf(any())).thenReturn(java.util.Map.of());
        // 默认免运费：M29 之前的用例都按「没有运费」验证金额，各自需要运费的用例单独打桩
        when(freightRuleService.freightOf(any())).thenReturn(java.math.BigDecimal.ZERO);
        // 默认没有活动命中：M30 之前的用例都按「没有活动优惠」验证金额
        when(promotionService.hit(any())).thenReturn(null);
        service = new OrderService(orderMapper, orderItemMapper, orderPackageMapper,
                orderPackageItemMapper, skuMapper, spuMapper, cartService,
                mock(com.yichen.mall.product.service.StockLogService.class), refundMapper,
                afterSaleWindow, couponService, freightRuleService, promotionService, flashSaleService,
                pointService, 10, 30, noticeService);
    }

    private OrderCreateRequest request(Long... skuIds) {
        OrderCreateRequest request = new OrderCreateRequest();
        request.setSkuIds(List.of(skuIds));
        return request;
    }

    private Order order(long id, int status, long userId) {
        Order order = new Order();
        order.setId(id);
        order.setOrderNo("Y" + id);
        order.setUserId(userId);
        order.setStatus(status);
        order.setTotalAmount(new BigDecimal("39.80"));
        order.setPayAmount(new BigDecimal("39.80"));
        return order;
    }


    // ---------- M23 订单中心：倒计时 / 关键词 / 再来一单 ----------

    @Test
    void pageExposesPayDeadlineForUnpaidOrder() {
        Order order = order(ORDER_ID, OrderStatus.UNPAID.getCode(), USER_ID);
        order.setCreatedAt(java.time.LocalDateTime.now().minusMinutes(5));
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Map<String, Object> row = service.page(USER_ID, 1, 10, null, false, null).getRecords().get(0);

        assertNotNull(row.get("payDeadline"));
        long remain = ((Number) row.get("payRemainSeconds")).longValue();
        assertTrue(remain > 0 && remain <= 25 * 60, "剩余秒数应在 (0, 1500]，实际 " + remain);
    }

    @Test
    void pageHidesPayDeadlineForPaidOrder() {
        Order order = order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID);
        order.setCreatedAt(java.time.LocalDateTime.now().minusMinutes(5));
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Map<String, Object> row = service.page(USER_ID, 1, 10, 1, false, null).getRecords().get(0);

        assertNull(row.get("payDeadline"));
        assertNull(row.get("payRemainSeconds"));
    }

    // ---------- M47-0 订单列表商品明细 ----------

    private OrderItem item(long id, long orderId, long spuId, String name, int quantity) {
        OrderItem item = new OrderItem();
        item.setId(id);
        item.setOrderId(orderId);
        item.setSkuId(id * 10);
        item.setSpuId(spuId);
        item.setSkuName(name);
        item.setQuantity(quantity);
        item.setSkuPrice(new BigDecimal("19.90"));
        return item;
    }

    private Page<Order> singleOrderPage() {
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID)));
        page.setTotal(1);
        return page;
    }

    @Test
    void pageExposesItemPreviewWithImageAndCounts() {
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(singleOrderPage());
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                item(1, ORDER_ID, 700L, "灰枣 500g", 2),
                item(2, ORDER_ID, 700L, "灰枣 1kg", 1)));
        Spu spu = new Spu();
        spu.setId(700L);
        spu.setMainImage("https://img/700.png");
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu));

        Map<String, Object> row = service.page(USER_ID, 1, 10, null, false, null).getRecords().get(0);

        assertEquals(3, row.get("itemCount"), "件数是数量之和而非行数");
        assertEquals(2, row.get("lineCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) row.get("items");
        assertEquals(2, items.size());
        assertEquals("灰枣 500g", items.get(0).get("skuName"));
        assertEquals(2, items.get(0).get("quantity"));
        assertEquals("https://img/700.png", items.get(0).get("mainImage"));
        assertEquals(700L, items.get(0).get("spuId"));
    }

    @Test
    void pageTruncatesItemsToPreviewLimit() {
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(singleOrderPage());
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                item(1, ORDER_ID, 1L, "A", 1),
                item(2, ORDER_ID, 2L, "B", 1),
                item(3, ORDER_ID, 3L, "C", 1),
                item(4, ORDER_ID, 4L, "D", 1),
                item(5, ORDER_ID, 5L, "E", 1)));
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of());

        Map<String, Object> row = service.page(USER_ID, 1, 10, null, false, null).getRecords().get(0);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) row.get("items");
        assertEquals(3, items.size(), "列表只下发前 3 行");
        assertEquals(5, row.get("lineCount"), "lineCount 仍是真实行数，前端据此提示还有更多");
        assertEquals(5, row.get("itemCount"));
    }

    @Test
    void pageKeepsSkuNameWhenSpuDeleted() {
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(singleOrderPage());
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(1, ORDER_ID, 700L, "已删商品", 1)));
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of());

        Map<String, Object> row = service.page(USER_ID, 1, 10, null, false, null).getRecords().get(0);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) row.get("items");
        assertNull(items.get(0).get("mainImage"));
        assertEquals("已删商品", items.get(0).get("skuName"), "名称取下单快照，商品被删仍可展示");
    }

    @Test
    void pageSkipsItemQueryForEmptyPage() {
        Page<Order> empty = new Page<>();
        empty.setRecords(List.of());
        empty.setTotal(0);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(empty);

        service.page(USER_ID, 1, 10, null, false, null);

        verify(orderItemMapper, never()).selectList(any());
    }

    @Test
    void pageRejectsTooLongKeyword() {
        BizException e = assertThrows(BizException.class,
                () -> service.page(USER_ID, 1, 10, null, false, "x".repeat(33)));

        assertTrue(e.getMessage().contains("32"));
        verify(orderMapper, never()).selectPage(any(Page.class), any());
    }

    @Test
    void reorderAddsAvailableItemsAndReportsSkipped() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(1L, 11L, 2), orderItem(2L, 12L, 3)));
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.selectById(12L)).thenReturn(offlineSku(12L));

        Map<String, Object> result = service.reorder(USER_ID, ORDER_ID);

        assertEquals(1, result.get("added"));
        assertEquals(2, result.get("addedQty"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> skipped = (List<Map<String, Object>>) result.get("skipped");
        assertEquals(1, skipped.size());
        assertEquals(12L, skipped.get(0).get("skuId"));
        assertEquals("商品已下架", skipped.get(0).get("reason"));
        verify(cartService).add(eq(USER_ID), any());
    }

    @Test
    void reorderCapsQuantityByAvailableStock() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(1L, 11L, 5)));
        Sku limited = sku(11L, "19.90");
        limited.setStock(1);
        limited.setLockedStock(0);
        when(skuMapper.selectById(11L)).thenReturn(limited);

        Map<String, Object> result = service.reorder(USER_ID, ORDER_ID);

        assertEquals(1, result.get("added"));
        assertEquals(1, result.get("addedQty"));
        ArgumentCaptor<com.yichen.mall.trade.dto.CartItemRequest> captor =
                ArgumentCaptor.forClass(com.yichen.mall.trade.dto.CartItemRequest.class);
        verify(cartService).add(eq(USER_ID), captor.capture());
        assertEquals(1, captor.getValue().getQuantity());
    }

    @Test
    void reorderRejectsForeignOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(ORDER_ID, 1, USER_ID + 1));

        assertThrows(BizException.class, () -> service.reorder(USER_ID, ORDER_ID));
        verify(cartService, never()).add(any(), any());
    }

    private OrderItem item(long skuId, int quantity) {
        OrderItem item = new OrderItem();
        item.setSkuId(skuId);
        item.setQuantity(quantity);
        return item;
    }

    private OrderItem orderItem(long id, long skuId, int quantity) {
        OrderItem item = new OrderItem();
        item.setId(id);
        item.setOrderId(ORDER_ID);
        item.setSkuId(skuId);
        item.setSkuName("SKU-" + skuId);
        item.setQuantity(quantity);
        return item;
    }

    private Sku sku(long id, String price) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(200L);
        sku.setName("SKU-" + id);
        sku.setPrice(new BigDecimal(price));
        sku.setStock(50);
        sku.setLockedStock(0);
        sku.setStatus(1);
        return sku;
    }

    private Sku offlineSku(long id) {
        Sku sku = sku(id, "19.90");
        sku.setStatus(0);
        return sku;
    }

    @Test
    void createLocksStockInsertsOrderAndClearsCart() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Order.class).setId(ORDER_ID);
            return 1;
        });

        Map<String, Object> result = service.create(USER_ID, request(11L));

        assertEquals(ORDER_ID, result.get("orderId"));
        assertEquals(OrderStatus.UNPAID.getCode(), result.get("status"));
        assertEquals(new BigDecimal("39.80"), result.get("payAmount"));
        verify(orderMapper).insert(argThat((Order o) -> o.getUserId().equals(USER_ID)
                && o.getStatus() == OrderStatus.UNPAID.getCode()
                && o.getTotalAmount().compareTo(new BigDecimal("39.80")) == 0));
        verify(orderItemMapper).insert(argThat((OrderItem i) -> i.getOrderId().equals(ORDER_ID)
                && i.getSkuId().equals(11L)
                && i.getQuantity() == 2
                && i.getTotalAmount().compareTo(new BigDecimal("39.80")) == 0));
        verify(cartService).removeItems(USER_ID, List.of(11L));
    }

    @Test
    void createWithCouponAppliesDiscountAndLocksCoupon() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Order.class).setId(ORDER_ID);
            return 1;
        });
        when(couponService.prepare(USER_ID, 300L, new BigDecimal("39.80"), BigDecimal.ZERO))
                .thenReturn(new CouponService.CouponUse(30L, 300L, "双十二满减券", new BigDecimal("10.00")));

        OrderCreateRequest request = request(11L);
        request.setUserCouponId(300L);
        Map<String, Object> result = service.create(USER_ID, request);

        assertEquals(new BigDecimal("29.80"), result.get("payAmount"));
        assertEquals(new BigDecimal("10.00"), result.get("couponAmount"));
        verify(orderMapper).insert(argThat((Order o) -> o.getUserCouponId().equals(300L)
                && o.getCouponId().equals(30L)
                && o.getCouponAmount().compareTo(new BigDecimal("10.00")) == 0
                && o.getPayAmount().compareTo(new BigDecimal("29.80")) == 0));
        verify(couponService).lockToOrder(USER_ID, 300L, ORDER_ID);
    }

    // ---------- M29 运费 ----------

    @Test
    void createAddsFreightToPayAmount() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Order.class).setId(ORDER_ID);
            return 1;
        });
        when(freightRuleService.freightOf(new BigDecimal("39.80"))).thenReturn(new BigDecimal("8.00"));

        Map<String, Object> result = service.create(USER_ID, request(11L));

        assertEquals(new BigDecimal("8.00"), result.get("freightAmount"));
        assertEquals(new BigDecimal("47.80"), result.get("payAmount"));
        verify(orderMapper).insert(argThat((Order o) ->
                o.getFreightAmount().compareTo(new BigDecimal("8.00")) == 0
                        && o.getTotalAmount().compareTo(new BigDecimal("39.80")) == 0
                        && o.getPayAmount().compareTo(new BigDecimal("47.80")) == 0));
    }

    @Test
    void createKeepsCouponDiscountOnlyOnGoodsAndStillChargesFreight() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Order.class).setId(ORDER_ID);
            return 1;
        });
        when(freightRuleService.freightOf(new BigDecimal("39.80"))).thenReturn(new BigDecimal("8.00"));
        when(couponService.prepare(USER_ID, 300L, new BigDecimal("39.80"), BigDecimal.ZERO))
                .thenReturn(new CouponService.CouponUse(30L, 300L, "双十二满减券", new BigDecimal("10.00")));

        OrderCreateRequest request = request(11L);
        request.setUserCouponId(300L);
        Map<String, Object> result = service.create(USER_ID, request);

        // 优惠只打商品额：39.80 − 10.00 + 8.00 = 37.80，运费没被券折掉
        assertEquals(new BigDecimal("37.80"), result.get("payAmount"));
        assertEquals(new BigDecimal("8.00"), result.get("freightAmount"));
    }

    // ---------- M31 限时折扣 ----------

    private com.yichen.mall.product.service.FlashSaleService.FlashPrice flashPrice(long skuId, String origin,
                                                                                  String promo) {
        return new com.yichen.mall.product.service.FlashSaleService.FlashPrice(skuId, 9L, "周末闪促",
                java.time.LocalDateTime.now().minusHours(1), java.time.LocalDateTime.now().plusHours(5),
                new BigDecimal(origin), new BigDecimal(promo), new BigDecimal(promo));
    }

    @Test
    void createUsesFlashPriceAndSnapshotsOriginPrice() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "149.00"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(flashSaleService.pricesOf(any())).thenReturn(Map.of(11L, flashPrice(11L, "149.00", "99.00")));
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Order.class).setId(ORDER_ID);
            return 1;
        });

        Map<String, Object> result = service.create(USER_ID, request(11L));

        // 成交价 99 × 2 = 198，原价 149 × 2 = 298，折扣省 100
        assertEquals(new BigDecimal("198.00"), result.get("payAmount"));
        assertEquals(new BigDecimal("100.00"), result.get("discountAmount"));
        verify(orderItemMapper).insert(argThat((OrderItem it) -> it.getSkuPrice().compareTo(new BigDecimal("99.00")) == 0
                && it.getOriginPrice().compareTo(new BigDecimal("149.00")) == 0
                && it.getTotalAmount().compareTo(new BigDecimal("198.00")) == 0
                && Long.valueOf(9L).equals(it.getFlashSaleId())
                && "周末闪促".equals(it.getFlashSaleName())));
    }

    @Test
    void estimateReportsFlashDiscountAndDiscountPriceTotal() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "149.00"));
        when(flashSaleService.pricesOf(any())).thenReturn(Map.of(11L, flashPrice(11L, "149.00", "99.00")));
        when(freightRuleService.described(new BigDecimal("198.00"))).thenAnswer(invocation -> Map.of());

        OrderEstimateRequest request = new OrderEstimateRequest();
        request.setSkuIds(List.of(11L));
        Map<String, Object> result = service.estimate(USER_ID, request);

        assertEquals(new BigDecimal("198.00"), result.get("totalAmount"));
        assertEquals(new BigDecimal("100.00"), result.get("discountAmount"));
        assertEquals(new BigDecimal("198.00"), result.get("payAmount"));
        verify(skuMapper, never()).lockStock(anyLong(), anyInt());
    }

    @Test
    void detailReturnsItemOriginPriceAndOrderDiscount() {
        Order order = order(ORDER_ID, 1, USER_ID);
        order.setTotalAmount(new BigDecimal("198.00"));
        order.setPayAmount(new BigDecimal("198.00"));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        OrderItem item = new OrderItem();
        item.setId(1L);
        item.setOrderId(ORDER_ID);
        item.setSkuId(11L);
        item.setSpuId(1L);
        item.setSkuName("星辰 A3 青春版");
        item.setSkuPrice(new BigDecimal("99.00"));
        item.setOriginPrice(new BigDecimal("149.00"));
        item.setFlashSaleId(9L);
        item.setFlashSaleName("周末闪促");
        item.setQuantity(2);
        item.setTotalAmount(new BigDecimal("198.00"));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals(new BigDecimal("100.00"), detail.get("discountAmount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) detail.get("items");
        assertEquals(new BigDecimal("149.00"), items.get(0).get("originPrice"));
        assertEquals("周末闪促", items.get(0).get("flashSaleName"));
    }

    // ---------- M30 满减活动 ----------

    @Test
    void createAppliesPromotionBeforeCouponAndSnapshotsName() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Order.class).setId(ORDER_ID);
            return 1;
        });
        when(promotionService.hit(new BigDecimal("39.80")))
                .thenReturn(new PromotionService.PromotionHit(1L, "元旦满减", new BigDecimal("30.00"),
                        new BigDecimal("5.00"), "满 30 减 5"));
        when(couponService.prepare(USER_ID, 300L, new BigDecimal("39.80"), new BigDecimal("5.00")))
                .thenReturn(new CouponService.CouponUse(30L, 300L, "双十二满减券", new BigDecimal("10.00")));

        OrderCreateRequest request = request(11L);
        request.setUserCouponId(300L);
        Map<String, Object> result = service.create(USER_ID, request);

        // 先活动后券：39.80 − 5.00 − 10.00 = 24.80
        assertEquals(new BigDecimal("5.00"), result.get("promotionAmount"));
        assertEquals(new BigDecimal("24.80"), result.get("payAmount"));
        verify(orderMapper).insert(argThat((Order o) -> o.getPromotionId().equals(1L)
                && "元旦满减".equals(o.getPromotionName())
                && o.getPromotionAmount().compareTo(new BigDecimal("5.00")) == 0
                && o.getCouponAmount().compareTo(new BigDecimal("10.00")) == 0
                && o.getPayAmount().compareTo(new BigDecimal("24.80")) == 0));
    }

    @Test
    void estimateReturnsPromotionRuleAndPassesDiscountToCoupon() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(promotionService.hit(new BigDecimal("39.80")))
                .thenReturn(new PromotionService.PromotionHit(1L, "元旦满减", new BigDecimal("30.00"),
                        new BigDecimal("5.00"), "满 30 减 5"));
        when(couponService.prepare(USER_ID, 300L, new BigDecimal("39.80"), new BigDecimal("5.00")))
                .thenReturn(new CouponService.CouponUse(30L, 300L, "双十二满减券", new BigDecimal("6.00")));
        when(freightRuleService.described(new BigDecimal("39.80"))).thenAnswer(invocation -> Map.of());

        OrderEstimateRequest request = new OrderEstimateRequest();
        request.setSkuIds(List.of(11L));
        request.setUserCouponId(300L);
        Map<String, Object> result = service.estimate(USER_ID, request);

        assertEquals(new BigDecimal("5.00"), result.get("promotionAmount"));
        assertEquals("元旦满减", result.get("promotionName"));
        assertEquals(new BigDecimal("28.80"), result.get("payAmount"));
        @SuppressWarnings("unchecked")
        Map<String, Object> promotionRule = (Map<String, Object>) result.get("promotionRule");
        assertEquals("满 30 减 5", promotionRule.get("text"));
        // 试算只读
        verify(skuMapper, never()).lockStock(anyLong(), anyInt());
        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    void estimateUsesSameAmountsAsCreate() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(freightRuleService.freightOf(new BigDecimal("39.80"))).thenReturn(new BigDecimal("8.00"));
        when(freightRuleService.described(new BigDecimal("39.80"))).thenAnswer(invocation -> {
            Map<String, Object> view = new java.util.LinkedHashMap<>();
            view.put("freightAmount", new BigDecimal("8.00"));
            view.put("freeShipping", false);
            view.put("freightText", "满 99 元包邮，未满收 8 元运费");
            return view;
        });

        OrderEstimateRequest request = new OrderEstimateRequest();
        request.setSkuIds(List.of(11L));
        Map<String, Object> result = service.estimate(USER_ID, request);

        assertEquals(new BigDecimal("39.80"), result.get("totalAmount"));
        assertEquals(new BigDecimal("8.00"), result.get("freightAmount"));
        assertEquals(new BigDecimal("47.80"), result.get("payAmount"));
        assertEquals(new BigDecimal("0.00"), result.get("couponAmount"));
        assertNotNull(result.get("freightRule"));
        // 试算只读：不锁库存、不建单、不动购物车
        verify(skuMapper, never()).lockStock(anyLong(), anyInt());
        verify(orderMapper, never()).insert(any(Order.class));
        verify(cartService, never()).removeItems(anyLong(), any());
    }

    @Test
    void estimateAppliesPointsAfterCouponAndBeforeFreight() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(freightRuleService.freightOf(new BigDecimal("39.80"))).thenReturn(new BigDecimal("8.00"));
        when(freightRuleService.described(any())).thenReturn(Map.of());
        when(pointService.normalizeUsed(eq(USER_ID), any(), eq(2000))).thenReturn(2000L);
        when(pointService.amountOf(2000L)).thenReturn(new BigDecimal("20.00"));
        when(pointService.available(USER_ID)).thenReturn(2600L);
        when(pointService.maxPoints(eq(USER_ID), any())).thenReturn(3900L);

        OrderEstimateRequest request = new OrderEstimateRequest();
        request.setSkuIds(List.of(11L));
        request.setPointsUsed(2000);
        Map<String, Object> result = service.estimate(USER_ID, request);

        // 39.80 − 20.00 积分 + 8.00 运费 = 27.80
        assertEquals(Integer.valueOf(2000), result.get("pointsUsed"));
        assertEquals(new BigDecimal("20.00"), result.get("pointsAmount"));
        assertEquals(new BigDecimal("27.80"), result.get("payAmount"));
        assertEquals(Integer.valueOf(2600), result.get("availablePoints"));
        assertEquals(Integer.valueOf(3900), result.get("maxPoints"));
        // 试算不动账户、不落单
        verify(pointService, never()).freeze(anyLong(), anyLong());
        verify(pointService, never()).settle(any(Order.class));
    }

    @Test
    void createFreezesPointsAndSnapshotsUsedAmount() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(2);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 2)).thenReturn(1);
        when(freightRuleService.freightOf(new BigDecimal("39.80"))).thenReturn(BigDecimal.ZERO);
        when(pointService.normalizeUsed(eq(USER_ID), any(), eq(1000))).thenReturn(1000L);
        when(pointService.amountOf(1000L)).thenReturn(new BigDecimal("10.00"));
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            Order saved = invocation.getArgument(0);
            saved.setId(ORDER_ID);
            return 1;
        });

        OrderCreateRequest request = request(11L);
        request.setPointsUsed(1000);
        Map<String, Object> result = service.create(USER_ID, request);

        // 39.80 − 10.00 = 29.80
        assertEquals(new BigDecimal("29.80"), result.get("payAmount"));
        assertEquals(Integer.valueOf(1000), result.get("pointsUsed"));
        assertEquals(new BigDecimal("10.00"), result.get("pointsAmount"));
        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper).insert(captor.capture());
        assertEquals(Integer.valueOf(1000), captor.getValue().getPointsUsed());
        assertEquals(new BigDecimal("10.00"), captor.getValue().getPointsAmount());
        verify(pointService).freeze(USER_ID, 1000L);
    }

    @Test
    void createSkipsFreezeWhenNoPointsUsed() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(1);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 1)).thenReturn(1);
        when(freightRuleService.freightOf(any())).thenReturn(BigDecimal.ZERO);
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            Order saved = invocation.getArgument(0);
            saved.setId(ORDER_ID);
            return 1;
        });

        service.create(USER_ID, request(11L));

        verify(pointService, never()).freeze(anyLong(), anyLong());
    }

    @Test
    void cancelReleasesFrozenPoints() {
        Order order = order(ORDER_ID, OrderStatus.UNPAID.getCode(), USER_ID);
        order.setPointsUsed(500);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, 2)));

        service.cancel(USER_ID, ORDER_ID);

        verify(pointService).release(order);
    }

    @Test
    void estimateRejectsWhenAvailableStockIsShort() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(5);
        Sku sku = sku(11L, "19.90");
        sku.setStock(3);
        sku.setLockedStock(0);
        when(skuMapper.selectById(11L)).thenReturn(sku);

        OrderEstimateRequest request = new OrderEstimateRequest();
        request.setSkuIds(List.of(11L));

        BizException ex = assertThrows(BizException.class, () -> service.estimate(USER_ID, request));
        assertTrue(ex.getMessage().contains("库存不足"));
        verify(skuMapper, never()).lockStock(anyLong(), anyInt());
    }

    @Test
    void createRejectsDuplicateSkus() {
        assertThrows(BizException.class, () -> service.create(USER_ID, request(11L, 11L)));

        verifyNoInteractions(cartService);
        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    void createRejectsMoreThanMaxSkus() {
        Long[] skuIds = new Long[101];
        for (int i = 0; i < skuIds.length; i++) {
            skuIds[i] = (long) (i + 1);
        }

        BizException ex = assertThrows(BizException.class,
                () -> service.create(USER_ID, request(skuIds)));

        assertTrue(ex.getMessage().contains("最多结算"));
        verifyNoInteractions(cartService);
        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    void createRejectsNullSkuId() {
        OrderCreateRequest request = new OrderCreateRequest();
        request.setSkuIds(new ArrayList<>(Arrays.asList((Long) null)));

        BizException ex = assertThrows(BizException.class, () -> service.create(USER_ID, request));

        assertTrue(ex.getMessage().contains("空值"));
        verifyNoInteractions(cartService);
    }

    @Test
    void pageClampsPageNoAndPageSize() {
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(new Page<>());

        service.page(USER_ID, -5, 100_000, null, false, null);

        ArgumentCaptor<Page<Order>> captor = ArgumentCaptor.forClass(Page.class);
        verify(orderMapper).selectPage(captor.capture(), any());
        assertEquals(1L, captor.getValue().getCurrent());
        assertEquals(100L, captor.getValue().getSize());
    }

    @Test
    void pageFiltersOrdersWithAfterSale() {
        when(refundMapper.listOrderIdsByUser(USER_ID)).thenReturn(List.of(3L, 5L));
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(new Page<>());

        service.page(USER_ID, 1, 10, null, true, null);

        // 售后页签先查该用户有售后的订单 id，再把 id 集合拼进订单查询（SQL 形态由真实库冒烟兜底）
        verify(refundMapper).listOrderIdsByUser(USER_ID);
        verify(orderMapper).selectPage(any(Page.class), any());
    }

    @Test
    void pageDecoratesAfterSaleSummary() {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setUserId(USER_ID);
        order.setStatus(1);
        order.setOrderNo("Y1");
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Refund refund = new Refund();
        refund.setOrderId(ORDER_ID);
        refund.setStatus(4);
        refund.setQuantityTotal(2);
        when(refundMapper.listByOrderIds(List.of(ORDER_ID))).thenReturn(List.of(refund));

        Map<String, Object> row = service.page(USER_ID, 1, 10, null, false, null).getRecords().get(0);

        assertEquals(Boolean.TRUE, row.get("afterSaleInProgress"));
        assertEquals(4, row.get("afterSaleStatus"));
        assertEquals(2, row.get("afterSaleQuantity"));
        assertEquals(1, row.get("afterSaleCount"));
    }

    @Test
    void pageSkipsQueryWhenNoAfterSaleOrder() {
        when(refundMapper.listOrderIdsByUser(USER_ID)).thenReturn(List.of());

        var result = service.page(USER_ID, 1, 10, null, true, null);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
        verify(orderMapper, never()).selectPage(any(Page.class), any());
    }

    @Test
    void createRejectsWhenStockNotEnough() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(1);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 1)).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.create(USER_ID, request(11L)));

        assertTrue(ex.getMessage().contains("库存不足"));
        assertTrue(ex.getMessage().contains("仅剩"), "报错应带剩余件数，便于前端提示：" + ex.getMessage());
        verify(orderMapper, never()).insert(any(Order.class));
        verify(cartService, never()).removeItems(any(), any());
    }

    @Test
    void createRejectsSkuMissingFromCart() {
        when(cartService.getQuantity(USER_ID, 11L))
                .thenThrow(new BizException("购物车中不存在该商品：11"));

        assertThrows(BizException.class, () -> service.create(USER_ID, request(11L)));

        verify(skuMapper, never()).selectById(any());
        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    void createRetriesWithNewOrderNoWhenUniqueKeyCollides() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(1);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 1)).thenReturn(1);
        List<String> attemptedOrderNos = new ArrayList<>();
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            Order inserted = invocation.getArgument(0, Order.class);
            attemptedOrderNos.add(inserted.getOrderNo());
            if (attemptedOrderNos.size() == 1) {
                throw new DuplicateKeyException("uk_order_no");
            }
            inserted.setId(ORDER_ID);
            return 1;
        });

        Map<String, Object> result = service.create(USER_ID, request(11L));

        assertEquals(ORDER_ID, result.get("orderId"));
        assertEquals(2, attemptedOrderNos.size());
        assertEquals(2, attemptedOrderNos.stream().distinct().count(),
                "重试必须重新生成订单号，不能复用碰撞的旧号");
    }

    @Test
    void createFailsAfterOrderNoRetriesExhausted() {
        when(cartService.getQuantity(USER_ID, 11L)).thenReturn(1);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, "19.90"));
        when(skuMapper.lockStock(11L, 1)).thenReturn(1);
        when(orderMapper.insert(any(Order.class)))
                .thenThrow(new DuplicateKeyException("uk_order_no"));

        BizException ex = assertThrows(BizException.class, () -> service.create(USER_ID, request(11L)));

        assertTrue(ex.getMessage().contains("订单创建失败"));
        verify(orderMapper, times(3)).insert(any(Order.class));
    }

    @Test
    void cancelReplenishesOnlyAfterConditionalUpdateWins() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.UNPAID.getCode(), USER_ID));
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, 2)));

        service.cancel(USER_ID, ORDER_ID);

        verify(orderMapper).transitStatus(eq(ORDER_ID), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any());
        verify(skuMapper).unlockReplenish(11L, 2);
        // 取消要顺带退券，否则券被作废订单永远占着
        verify(couponService).releaseByOrder(ORDER_ID);
        // 禁止回退到整行 updateById，否则会覆盖并发写入的支付状态
        verify(orderMapper, never()).updateById(any(Order.class));
    }

    @Test
    void cancelDoesNotReplenishWhenConcurrentChangeWins() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.UNPAID.getCode(), USER_ID));
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any())).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.cancel(USER_ID, ORDER_ID));

        assertTrue(ex.getMessage().contains("订单状态已变更"));
        verify(skuMapper, never()).unlockReplenish(anyLong(), anyInt());
        verify(orderItemMapper, never()).selectList(any());
        verify(orderMapper, never()).updateById(any(Order.class));
    }

    @Test
    void cancelPaidOrderIsRejectedBeforeWriting() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));

        BizException ex = assertThrows(BizException.class, () -> service.cancel(USER_ID, ORDER_ID));

        assertTrue(ex.getMessage().contains("不允许从 PAID"));
        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
        verify(skuMapper, never()).unlockReplenish(anyLong(), anyInt());
    }

    @Test
    void cancelByOtherUserIsRejected() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.UNPAID.getCode(), 8L));

        assertThrows(BizException.class, () -> service.cancel(USER_ID, ORDER_ID));

        verify(orderMapper, never()).transitStatus(anyLong(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void timeoutCancelReplenishesOnlyOrdersActuallyWon() {
        Order unpaid = order(101L, OrderStatus.UNPAID.getCode(), USER_ID);
        Order paid = order(102L, OrderStatus.UNPAID.getCode(), USER_ID);
        when(orderMapper.selectList(any())).thenReturn(List.of(unpaid, paid));
        when(orderMapper.transitStatus(eq(101L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any())).thenReturn(1);
        // 102 在扫描后被支付：条件更新 0 行，必须跳过且不回补
        when(orderMapper.transitStatus(eq(102L), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any())).thenReturn(0);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, 2)));

        int cancelled = service.cancelTimeoutOrders(30);

        assertEquals(1, cancelled, "只统计真正关闭的订单");
        verify(skuMapper, times(1)).unlockReplenish(11L, 2);
        verify(orderMapper, never()).updateById(any(Order.class));
    }

    /** 发货请求：默认顺丰 + 合规单号，单测里按需替换字段。 */
    private ShipRequest shipRequest() {
        ShipRequest request = new ShipRequest();
        request.setCompany("顺丰速运");
        request.setTrackingNo("SF1234567890");
        return request;
    }

    @Test
    void shipMovesPaidToShippedConditionally() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderMapper.shipOrder(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.SHIPPED.getCode()), any(LocalDateTime.class),
                eq("顺丰速运"), eq("SF1234567890"))).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 1)));
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(500L);
            return 1;
        });

        service.ship(ORDER_ID, shipRequest());

        verify(orderMapper).shipOrder(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.SHIPPED.getCode()), any(LocalDateTime.class),
                eq("顺丰速运"), eq("SF1234567890"));
    }

    @Test
    void shipNormalizesTrackingNo() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderMapper.shipOrder(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.SHIPPED.getCode()), any(LocalDateTime.class),
                eq("京东物流"), eq("JD-88X99"))).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 1)));
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(500L);
            return 1;
        });
        ShipRequest request = new ShipRequest();
        request.setCompany(" 京东物流 ");
        request.setTrackingNo("  jd-88x99 ");

        service.ship(ORDER_ID, request);

        verify(orderMapper).shipOrder(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.SHIPPED.getCode()), any(LocalDateTime.class),
                eq("京东物流"), eq("JD-88X99"));
    }

    @Test
    void shipRejectsBlankCompanyOrShortTrackingNo() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        ShipRequest noCompany = shipRequest();
        noCompany.setCompany("  ");
        BizException companyError = assertThrows(BizException.class,
                () -> service.ship(ORDER_ID, noCompany));
        assertTrue(companyError.getMessage().contains("快递公司"));

        ShipRequest shortNo = shipRequest();
        shortNo.setTrackingNo("A1");
        BizException noError = assertThrows(BizException.class,
                () -> service.ship(ORDER_ID, shortNo));
        assertTrue(noError.getMessage().contains("运单号"));

        ShipRequest badChars = shipRequest();
        badChars.setTrackingNo("SF 123#456");
        BizException charError = assertThrows(BizException.class,
                () -> service.ship(ORDER_ID, badChars));
        assertTrue(charError.getMessage().contains("运单号"));

        verify(orderMapper, never()).shipOrder(anyLong(), anyInt(), anyInt(), any(),
                anyString(), anyString());
    }

    @Test
    void shipRejectsUnpaidOrder() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.UNPAID.getCode(), USER_ID));

        assertThrows(BizException.class, () -> service.ship(ORDER_ID, shipRequest()));

        verify(orderMapper, never()).shipOrder(anyLong(), anyInt(), anyInt(), any(),
                anyString(), anyString());
    }

    @Test
    void shipUnknownOrderIsRejected() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.ship(ORDER_ID, shipRequest()));

        assertTrue(ex.getMessage().contains("订单不存在"));
        verify(orderMapper, never()).shipOrder(anyLong(), anyInt(), anyInt(), any(),
                anyString(), anyString());
    }

    @Test
    void confirmReceptionMovesShippedToCompleted() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID));
        when(orderMapper.confirmReceipt(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), any(LocalDateTime.class))).thenReturn(1);

        service.confirm(USER_ID, ORDER_ID);

        verify(orderMapper).confirmReceipt(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), any(LocalDateTime.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void detailIncludesItemSnapshotAndSpuInfo() {
        Order order = order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID);
        order.setReceiverName("张三");
        order.setReceiverPhone("13800001111");
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        OrderItem first = item(11L, 2);
        first.setId(1L);
        first.setSpuId(200L);
        first.setSkuName("灰枣 500g");
        OrderItem second = item(12L, 1);
        second.setId(2L);
        second.setSpuId(201L);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(first, second));
        Spu spu = new Spu();
        spu.setId(200L);
        spu.setName("新疆灰枣");
        spu.setMainImage("/goods/dates.svg");
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu));

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals("张三", detail.get("receiverName"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) detail.get("items");
        assertEquals(2, items.size());
        assertEquals("新疆灰枣", items.get(0).get("spuName"));
        assertEquals("/goods/dates.svg", items.get(0).get("mainImage"));
        assertEquals(null, items.get(1).get("spuName"));
    }

    @Test
    void detailRejectsOtherUsersOrder() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), 999L));

        BizException ex = assertThrows(BizException.class, () -> service.detail(USER_ID, ORDER_ID));
        assertTrue(ex.getMessage().contains("订单不存在"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminDetailSkipsOwnershipCheck() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), 999L));
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.adminDetail(ORDER_ID);

        assertEquals(ORDER_ID, detail.get("id"));
        assertTrue(((List<Map<String, Object>>) detail.get("items")).isEmpty());
    }

    @Test
    void adminDetailRejectsMissingOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.adminDetail(ORDER_ID));
        assertTrue(ex.getMessage().contains("订单不存在"));
    }

    @Test
    void adminCancelMovesUnpaidAndReplenishes() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.UNPAID.getCode(), 999L));
        when(orderMapper.transitStatus(eq(ORDER_ID), eq(OrderStatus.UNPAID.getCode()),
                eq(OrderStatus.CANCELLED.getCode()), isNull(), any())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(item(11L, 2)));

        service.adminCancel(ORDER_ID);

        verify(skuMapper).unlockReplenish(11L, 2);
    }

    @Test
    void adminCancelRejectsMissingOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.adminCancel(ORDER_ID));
        assertTrue(ex.getMessage().contains("订单不存在"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageWrapsRecordsWithStatus() {
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order(ORDER_ID, OrderStatus.PAID.getCode(), 999L)));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.adminPage(1, 10, OrderStatus.PAID.getCode(), null);

        assertEquals(1L, result.getTotal());
        assertEquals(OrderStatus.PAID.getCode(), result.getRecords().get(0).get("status"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageFiltersByOrderNoLike() {
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order(ORDER_ID, OrderStatus.REFUNDED.getCode(), USER_ID)));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.adminPage(1, 10, OrderStatus.REFUNDED.getCode(), "Y2026");

        assertEquals(1L, result.getTotal());
        assertEquals(OrderStatus.REFUNDED.getCode(), result.getRecords().get(0).get("status"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageReportsPackageProgress() {
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID)));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(1L, 1000L, 2)));
        OrderPackage pack = new OrderPackage();
        pack.setId(7L);
        pack.setOrderId(ORDER_ID);
        pack.setSeq(1);
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(orderPackageItemMapper.selectList(any())).thenReturn(List.of(packageItem(1L, 1)));

        var row = service.adminPage(1, 10, null, null).getRecords().get(0);

        assertEquals(1, row.get("packageCount"));
        assertEquals(1, row.get("shippedItemCount"));
        assertEquals(2, row.get("itemCount"));
        assertEquals(false, row.get("allShipped"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageTreatsLegacyShipNoAsOneFullPackage() {
        Order shipped = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        shipped.setShipCompany("顺丰速运");
        shipped.setShipNo("SF1234567");
        Page<Order> page = new Page<>();
        page.setRecords(List.of(shipped));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(1L, 1000L, 2)));

        var row = service.adminPage(1, 10, null, null).getRecords().get(0);

        assertEquals(1, row.get("packageCount"));
        assertEquals(2, row.get("shippedItemCount"));
        assertEquals(true, row.get("allShipped"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminPageShipsItemBriefWithOneQuery() {
        Page<Order> page = new Page<>();
        page.setRecords(List.of(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID)));
        page.setTotal(1);
        when(orderMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(
                orderItem(1L, 1000L, 2), orderItem(2L, 1001L, 1)));

        var row = service.adminPage(1, 10, null, null).getRecords().get(0);

        List<Map<String, Object>> items = (List<Map<String, Object>>) row.get("items");
        assertEquals(2, items.size());
        assertEquals("SKU-1000", items.get(0).get("skuName"));
        assertEquals(2, items.get(0).get("quantity"));
        assertEquals(3, row.get("itemCount"));
        assertEquals(2, row.get("lineCount"));
        // 明细只查一次：decorateItemsBrief 下发后 decoratePackagesBrief 复用 itemCount
        verify(orderItemMapper, times(1)).selectList(any());
    }

    @Test
    void confirmReceptionFailsWhenStatusChangedConcurrently() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID));
        when(orderMapper.confirmReceipt(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), any(LocalDateTime.class))).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> service.confirm(USER_ID, ORDER_ID));

        assertTrue(ex.getMessage().contains("订单状态已变更"));
    }

    @Test
    void confirmReceptionWritesFinishTimeInSameUpdate() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID));
        when(orderMapper.confirmReceipt(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), any(LocalDateTime.class))).thenReturn(1);

        service.confirm(USER_ID, ORDER_ID);

        ArgumentCaptor<LocalDateTime> captor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(orderMapper).confirmReceipt(eq(ORDER_ID), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), captor.capture());
        assertTrue(captor.getValue() != null, "确认收货必须同时写入 finish_time");
    }

    @Test
    void detailExposesAfterSaleWindowForCompletedOrder() {
        Order order = order(ORDER_ID, OrderStatus.COMPLETED.getCode(), USER_ID);
        order.setFinishTime(LocalDateTime.now().minusDays(10));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals(order.getFinishTime(), detail.get("finishTime"));
        assertTrue(detail.get("afterSaleDeadline") != null);
        assertEquals(5L, detail.get("afterSaleDaysLeft"));
        assertEquals(false, detail.get("afterSaleExpired"));
    }

    @Test
    void detailMarksExpiredCompletedOrder() {
        Order order = order(ORDER_ID, OrderStatus.COMPLETED.getCode(), USER_ID);
        order.setFinishTime(LocalDateTime.now().minusDays(16));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals(true, detail.get("afterSaleExpired"));
        assertEquals(0L, detail.get("afterSaleDaysLeft"));
    }

    @Test
    void detailHasNoWindowForShippedOrder() {
        Order order = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals(null, detail.get("afterSaleDeadline"));
        assertEquals(null, detail.get("afterSaleDaysLeft"));
        assertEquals(false, detail.get("afterSaleExpired"));
    }

    @Test
    void createLocksSkusInAscendingOrder() {
        when(cartService.getQuantity(anyLong(), anyLong())).thenReturn(1);
        when(skuMapper.selectById(anyLong())).thenAnswer(inv -> {
            Sku sku = new Sku();
            sku.setId(inv.getArgument(0));
            sku.setSpuId(1L);
            sku.setName("x");
            sku.setPrice(new BigDecimal("9.90"));
            sku.setStatus(1);
            return sku;
        });
        when(skuMapper.lockStock(anyLong(), eq(1))).thenReturn(1);
        when(orderMapper.insert(any(Order.class))).thenAnswer(inv -> {
            ((Order) inv.getArgument(0)).setId(1L);
            return 1;
        });

        service.create(7L, request(30L, 10L, 20L));

        InOrder inOrder = inOrder(skuMapper);
        inOrder.verify(skuMapper).lockStock(10L, 1);
        inOrder.verify(skuMapper).lockStock(20L, 1);
        inOrder.verify(skuMapper).lockStock(30L, 1);
    }

    @Test
    void shipWritesShipTimeInSameUpdate() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderMapper.shipOrder(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.SHIPPED.getCode()), any(LocalDateTime.class),
                anyString(), anyString())).thenReturn(1);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 1)));
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(500L);
            return 1;
        });

        service.ship(ORDER_ID, shipRequest());

        ArgumentCaptor<LocalDateTime> captor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(orderMapper).shipOrder(eq(ORDER_ID), eq(OrderStatus.PAID.getCode()),
                eq(OrderStatus.SHIPPED.getCode()), captor.capture(),
                eq("顺丰速运"), eq("SF1234567890"));
        assertTrue(captor.getValue() != null, "发货必须同时写入 ship_time，自动确认才有锚点");
    }

    @Test
    void shipRejectsConcurrentStateChange() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 1)));
        when(orderMapper.shipOrder(anyLong(), anyInt(), anyInt(), any(LocalDateTime.class),
                anyString(), anyString())).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.ship(ORDER_ID, shipRequest()));

        assertTrue(ex.getMessage().contains("订单状态已变更"));
    }

    @Test
    void detailReturnsShipLogistics() {
        Order order = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        order.setShipTime(LocalDateTime.now().minusDays(1));
        order.setShipCompany("顺丰速运");
        order.setShipNo("SF1234567890");
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals("顺丰速运", detail.get("shipCompany"));
        assertEquals("SF1234567890", detail.get("shipNo"));
    }

    @Test
    void autoConfirmIsDisabledWhenDaysNotPositive() {
        assertEquals(0, service.autoConfirmShippedOrders(0));
        assertEquals(0, service.autoConfirmShippedOrders(-3));

        verify(orderMapper, never()).selectShippedBefore(anyInt(), any(), anyInt());
    }

    @Test
    void autoConfirmOnlyCountsOrdersActuallyMoved() {
        Order first = order(100L, OrderStatus.SHIPPED.getCode(), USER_ID);
        first.setShipTime(LocalDateTime.now().minusDays(11));
        Order second = order(101L, OrderStatus.SHIPPED.getCode(), USER_ID);
        second.setShipTime(LocalDateTime.now().minusDays(20));
        when(orderMapper.selectShippedBefore(eq(OrderStatus.SHIPPED.getCode()),
                any(LocalDateTime.class), eq(200))).thenReturn(List.of(first, second));
        when(orderMapper.autoConfirm(eq(100L), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(1);
        // 第二笔在扫描与更新之间被买家手动确认：条件更新 0 行，不能计入
        when(orderMapper.autoConfirm(eq(101L), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), any(LocalDateTime.class),
                any(LocalDateTime.class))).thenReturn(0);

        assertEquals(1, service.autoConfirmShippedOrders(10));

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> finish = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(orderMapper).autoConfirm(eq(100L), eq(OrderStatus.SHIPPED.getCode()),
                eq(OrderStatus.COMPLETED.getCode()), cutoff.capture(), finish.capture());
        assertTrue(cutoff.getValue().isBefore(LocalDateTime.now().minusDays(9)),
                "截止时间应为 now 减 N 天，只扫描过期订单");
        assertEquals(cutoff.getValue().plusDays(10).toLocalDate(),
                finish.getValue().toLocalDate(), "自动确认与手动确认同口径，写当前时间");
    }

    @Test
    void detailExposesAutoConfirmAtForShippedOrder() {
        LocalDateTime shipTime = LocalDateTime.now().minusDays(3).withNano(0);
        Order order = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        order.setShipTime(shipTime);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertEquals(shipTime, detail.get("shipTime"));
        assertEquals(10, detail.get("autoConfirmDays"));
        assertEquals(shipTime.plusDays(10), detail.get("autoConfirmAt"),
                "预计自动确认时间 = 发货时间 + N 天");
    }

    @Test
    void detailHasNoAutoConfirmAtWhenNotShipped() {
        Order order = order(ORDER_ID, OrderStatus.COMPLETED.getCode(), USER_ID);
        order.setShipTime(LocalDateTime.now().minusDays(30));
        order.setFinishTime(LocalDateTime.now().minusDays(20));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        assertTrue(detail.get("autoConfirmAt") == null, "已完成订单不再提示自动确认");
        assertEquals(10, detail.get("autoConfirmDays"));
    }

    // ---------- M20 拆包裹发货 ----------

    @Test
    void shipWithoutItemsCreatesSinglePackageWithAllItems() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderMapper.shipOrder(anyLong(), anyInt(), anyInt(), any(), anyString(), anyString()))
                .thenReturn(1);
        when(orderItemMapper.selectList(any()))
                .thenReturn(List.of(orderItem(900L, 11L, 2), orderItem(901L, 12L, 1)));
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(500L);
            return 1;
        });

        service.ship(ORDER_ID, shipRequest());

        ArgumentCaptor<OrderPackage> packCaptor = ArgumentCaptor.forClass(OrderPackage.class);
        verify(orderPackageMapper).insert(packCaptor.capture());
        OrderPackage pack = packCaptor.getValue();
        assertEquals(1, pack.getSeq());
        assertEquals("Y100-P1", pack.getPackageNo(), "包裹号 = 订单号-P{序号}");
        assertEquals(3, pack.getItemCount(), "件数 = 未发全部 2+1");
        verify(orderPackageItemMapper, times(2)).insert(any(OrderPackageItem.class));
    }

    @Test
    void shipWithItemsOnlyShipsSelectedAndDetailReportsRemaining() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderMapper.shipOrder(anyLong(), anyInt(), anyInt(), any(), anyString(), anyString()))
                .thenReturn(1);
        when(orderItemMapper.selectList(any()))
                .thenReturn(List.of(orderItem(900L, 11L, 2), orderItem(901L, 12L, 1)));
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(500L);
            return 1;
        });
        ShipRequest request = shipRequest();
        request.setItems(List.of(shipItem(900L, 1)));

        service.ship(ORDER_ID, request);

        ArgumentCaptor<OrderPackage> packCaptor = ArgumentCaptor.forClass(OrderPackage.class);
        verify(orderPackageMapper).insert(packCaptor.capture());
        assertEquals(1, packCaptor.getValue().getItemCount(), "只发勾选的 1 件");
        verify(orderPackageItemMapper, times(1)).insert(any(OrderPackageItem.class));
    }

    @Test
    void shipAppendsSecondPackageWithoutTouchingOrderStatus() {
        Order shipped = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        shipped.setShipTime(LocalDateTime.now().minusDays(1));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(shipped);
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(shipped);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 2)));
        when(orderPackageItemMapper.selectList(any()))
                .thenReturn(List.of(packageItem(900L, 1)));
        when(orderPackageMapper.selectCount(any())).thenReturn(1L);
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(501L);
            return 1;
        });
        ShipRequest request = shipRequest();
        request.setItems(List.of(shipItem(900L, 1)));

        service.ship(ORDER_ID, request);

        verify(orderMapper, never()).shipOrder(anyLong(), anyInt(), anyInt(), any(), anyString(), anyString());
        ArgumentCaptor<OrderPackage> packCaptor = ArgumentCaptor.forClass(OrderPackage.class);
        verify(orderPackageMapper).insert(packCaptor.capture());
        assertEquals(2, packCaptor.getValue().getSeq(), "追加包裹序号递增");
        assertEquals("Y100-P2", packCaptor.getValue().getPackageNo());
    }

    @Test
    void shipRejectsQuantityBeyondRemaining() {
        Order shipped = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(shipped);
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(shipped);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 2)));
        when(orderPackageItemMapper.selectList(any()))
                .thenReturn(List.of(packageItem(900L, 1)));
        ShipRequest request = shipRequest();
        request.setItems(List.of(shipItem(900L, 2)));

        BizException ex = assertThrows(BizException.class, () -> service.ship(ORDER_ID, request));

        assertTrue(ex.getMessage().contains("剩余 1 件"), "提示要给出剩余件数：" + ex.getMessage());
        verify(orderPackageMapper, never()).insert(any(OrderPackage.class));
    }

    @Test
    void shipRejectsWhenNothingLeft() {
        Order shipped = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(shipped);
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(shipped);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 1)));
        when(orderPackageItemMapper.selectList(any()))
                .thenReturn(List.of(packageItem(900L, 1)));

        BizException ex = assertThrows(BizException.class,
                () -> service.ship(ORDER_ID, shipRequest()));

        assertTrue(ex.getMessage().contains("已全部发货"), ex.getMessage());
        verify(orderPackageMapper, never()).insert(any(OrderPackage.class));
    }

    @Test
    void shipDoesNotInsertPackageWhenStatusChanged() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 1)));
        when(orderMapper.shipOrder(anyLong(), anyInt(), anyInt(), any(), anyString(), anyString()))
                .thenReturn(0);

        assertThrows(BizException.class, () -> service.ship(ORDER_ID, shipRequest()));

        verify(orderPackageMapper, never()).insert(any(OrderPackage.class));
        verify(noticeService, never()).publish(any());
    }

    @Test
    void shipNotifiesBuyerOnceOnFirstPackageOnly() {
        when(orderMapper.selectById(ORDER_ID))
                .thenReturn(order(ORDER_ID, OrderStatus.PAID.getCode(), USER_ID));
        when(orderMapper.shipOrder(anyLong(), anyInt(), anyInt(), any(), anyString(), anyString()))
                .thenReturn(1);
        when(orderItemMapper.selectList(any()))
                .thenReturn(List.of(orderItem(900L, 11L, 2), orderItem(901L, 12L, 1)));
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(500L);
            return 1;
        });

        service.ship(ORDER_ID, shipRequest());

        ArgumentCaptor<NoticeMessage> captor =
                ArgumentCaptor.forClass(NoticeMessage.class);
        verify(noticeService, times(1)).publish(captor.capture());
        NoticeMessage message = captor.getValue();
        assertEquals(NoticeTypes.ORDER_SHIPPED, message.type());
        assertEquals(USER_ID, message.memberId());
        assertEquals("Y100", message.bizNo());
        assertTrue(message.content().contains("共 3 件"), message.content());
    }

    @Test
    void appendedPackageDoesNotNotifyAgain() {
        Order shipped = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        shipped.setShipTime(LocalDateTime.now().minusDays(1));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(shipped);
        when(orderMapper.selectByIdForUpdate(ORDER_ID)).thenReturn(shipped);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 2)));
        when(orderPackageItemMapper.selectList(any())).thenReturn(List.of(packageItem(900L, 1)));
        when(orderPackageMapper.selectCount(any())).thenReturn(1L);
        when(orderPackageMapper.insert(any(OrderPackage.class))).thenAnswer(inv -> {
            ((OrderPackage) inv.getArgument(0)).setId(501L);
            return 1;
        });
        ShipRequest request = shipRequest();
        request.setItems(List.of(shipItem(900L, 1)));

        service.ship(ORDER_ID, request);

        verify(noticeService, never()).publish(any());
    }

    @Test
    void detailSynthesizesLegacyPackageFromOrderColumns() {
        Order order = order(ORDER_ID, OrderStatus.SHIPPED.getCode(), USER_ID);
        order.setShipCompany("顺丰速运");
        order.setShipNo("SF7788990011");
        order.setShipTime(LocalDateTime.now().minusDays(1));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(orderItem(900L, 11L, 2)));

        Map<String, Object> detail = service.detail(USER_ID, ORDER_ID);

        List<?> packages = (List<?>) detail.get("packages");
        assertEquals(1, packages.size(), "历史单合成一个包裹，前端只写一套渲染");
        Map<?, ?> pack = (Map<?, ?>) packages.get(0);
        assertEquals(true, pack.get("legacy"));
        assertEquals("SF7788990011", pack.get("trackingNo"));
        assertEquals(2, detail.get("shippedItemCount"));
        assertEquals(true, detail.get("allShipped"));
    }

    private ShipItemRequest shipItem(long orderItemId, int quantity) {
        ShipItemRequest row = new ShipItemRequest();
        row.setOrderItemId(orderItemId);
        row.setQuantity(quantity);
        return row;
    }

    private OrderPackageItem packageItem(long orderItemId, int quantity) {
        OrderPackageItem row = new OrderPackageItem();
        row.setOrderId(ORDER_ID);
        row.setOrderItemId(orderItemId);
        row.setQuantity(quantity);
        return row;
    }
}
