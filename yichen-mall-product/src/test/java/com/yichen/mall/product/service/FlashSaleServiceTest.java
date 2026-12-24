package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.FlashSaleRequest;
import com.yichen.mall.product.entity.FlashSale;
import com.yichen.mall.product.entity.FlashSaleItem;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.FlashSaleItemMapper;
import com.yichen.mall.product.mapper.FlashSaleMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 限时折扣单测（M31）：锁住四条不变量——成交价取 MIN(促销价, 原价)、促销价不低于原价不命中、
 * 时间窗/启停外不命中、同一 SKU 不允许两条启用活动时间窗重叠。
 */
class FlashSaleServiceTest {

    private FlashSaleMapper flashSaleMapper;
    private FlashSaleItemMapper itemMapper;
    private SkuMapper skuMapper;
    private SpuMapper spuMapper;
    private FlashSaleCache cache;
    private MutableClock clock;
    private FlashSaleService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, FlashSale.class);
        TableInfoHelper.initTableInfo(assistant, FlashSaleItem.class);
    }

    @BeforeEach
    void setUp() {
        flashSaleMapper = mock(FlashSaleMapper.class);
        itemMapper = mock(FlashSaleItemMapper.class);
        skuMapper = mock(SkuMapper.class);
        spuMapper = mock(SpuMapper.class);
        clock = new MutableClock(Instant.now());
        cache = new FlashSaleCache(30, 64, clock::nowMillis);
        service = new FlashSaleService(flashSaleMapper, itemMapper, skuMapper, spuMapper, cache, clock);
        when(flashSaleMapper.selectList(any())).thenReturn(List.of());
        when(itemMapper.selectList(any())).thenReturn(List.of());
    }

    private FlashSale sale(long id, String name, LocalDateTime start, LocalDateTime end, int enabled) {
        FlashSale sale = new FlashSale();
        sale.setId(id);
        sale.setTenantId(0L);
        sale.setName(name);
        sale.setStartTime(start);
        sale.setEndTime(end);
        sale.setEnabled(enabled);
        sale.setSortNo(10);
        return sale;
    }

    private FlashSaleItem item(long id, long saleId, long skuId, String promoPrice) {
        FlashSaleItem item = new FlashSaleItem();
        item.setId(id);
        item.setTenantId(0L);
        item.setSaleId(saleId);
        item.setSkuId(skuId);
        item.setPromoPrice(new BigDecimal(promoPrice));
        item.setSortNo(1);
        return item;
    }

    private Sku sku(long id, long spuId, String name, String price) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(spuId);
        sku.setName(name);
        sku.setPrice(new BigDecimal(price));
        sku.setStatus(1);
        return sku;
    }

    private FlashSaleRequest request(String name, LocalDateTime start, LocalDateTime end, Integer enabled,
                                     Long skuId, String promoPrice) {
        FlashSaleRequest request = new FlashSaleRequest();
        request.setName(name);
        request.setStartTime(start);
        request.setEndTime(end);
        request.setEnabled(enabled);
        FlashSaleRequest.Item item = new FlashSaleRequest.Item();
        item.setSkuId(skuId);
        item.setPromoPrice(new BigDecimal(promoPrice));
        request.setItems(List.of(item));
        return request;
    }

    @Test
    void priceUsesPromoWhenLowerThanOrigin() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectList(any())).thenReturn(List.of(sale(1L, "闪促", now.minusHours(1), now.plusHours(1), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L, 1L, 1002L, "1299.00")));
        when(flashSaleMapper.selectBatchIds(any())).thenReturn(
                List.of(sale(1L, "闪促", now.minusHours(1), now.plusHours(1), 1)));

        Map<Long, FlashSaleService.FlashPrice> prices = service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));
        FlashSaleService.FlashPrice price = prices.get(1002L);
        assertTrue(price.active());
        assertEquals(new BigDecimal("1299.00"), price.price());
        assertEquals(new BigDecimal("1499.00"), price.originPrice());
        assertEquals("闪促", price.saleName());
        assertEquals(1L, price.saleId());
    }

    @Test
    void promoNotLowerThanOriginIsNotHit() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectList(any())).thenReturn(List.of(sale(1L, "闪促", now.minusHours(1), now.plusHours(1), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L, 1L, 1002L, "1499.00")));
        when(flashSaleMapper.selectBatchIds(any())).thenReturn(
                List.of(sale(1L, "闪促", now.minusHours(1), now.plusHours(1), 1)));

        FlashSaleService.FlashPrice price = service.pricesOf(Map.of(1002L, new BigDecimal("1499.00"))).get(1002L);
        assertFalse(price.active());
        assertEquals(new BigDecimal("1499.00"), price.price());
        assertEquals(new BigDecimal("1499.00"), price.originPrice());
    }

    @Test
    void noActiveSaleMeansOriginPrice() {
        FlashSaleService.FlashPrice price = service.pricesOf(Map.of(1002L, new BigDecimal("1499.00"))).get(1002L);
        assertFalse(price.active());
        assertEquals(new BigDecimal("1499.00"), price.price());
        assertFalse(service.anyActive(List.of(1002L)));
    }

    @Test
    void emptySkuIdsSkipQuery() {
        assertTrue(service.pricesOf(Map.of()).isEmpty());
        assertFalse(service.anyActive(List.of()));
    }

    @Test
    void createRejectsPromoEqualToPrice() {
        when(flashSaleMapper.selectCount(any())).thenReturn(0L);
        when(skuMapper.selectById(1002L)).thenReturn(sku(1002L, 101L, "星辰 A3 青春版 128G", "1499.00"));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setStatus(1);
        when(spuMapper.selectById(101L)).thenReturn(spu);

        LocalDateTime now = LocalDateTime.now();
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request("闪促", now.minusHours(1), now.plusDays(1), 1, 1002L, "1499.00")));
        assertTrue(ex.getMessage().contains("促销价需低于原价"));
    }

    @Test
    void createRejectsOfflineSpu() {
        when(flashSaleMapper.selectCount(any())).thenReturn(0L);
        when(skuMapper.selectById(1002L)).thenReturn(sku(1002L, 101L, "星辰 A3 青春版 128G", "1499.00"));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setStatus(0);
        when(spuMapper.selectById(101L)).thenReturn(spu);

        LocalDateTime now = LocalDateTime.now();
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request("闪促", now.minusHours(1), now.plusDays(1), 1, 1002L, "1299.00")));
        assertTrue(ex.getMessage().contains("已下架"));
    }

    @Test
    void createRejectsOverlappingSkuWindow() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectCount(any())).thenReturn(0L);
        when(skuMapper.selectById(1002L)).thenReturn(sku(1002L, 101L, "星辰 A3 青春版 128G", "1499.00"));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setStatus(1);
        when(spuMapper.selectById(101L)).thenReturn(spu);
        // assertNoOverlap 首次查询拿到另一条启用活动，明细里挂着同一个 SKU
        when(flashSaleMapper.selectList(any())).thenReturn(
                List.of(sale(9L, "双十一闪促", now.minusDays(1), now.plusDays(2), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(9L, 9L, 1002L, "1199.00")));

        BizException ex = assertThrows(BizException.class, () -> service.create(
                request("周末闪促", now.minusHours(1), now.plusDays(1), 1, 1002L, "1299.00")));
        assertTrue(ex.getMessage().contains("双十一闪促"));
        assertTrue(ex.getMessage().contains("时间重叠"));
    }

    @Test
    void createRejectsDuplicatedName() {
        when(flashSaleMapper.selectCount(any())).thenReturn(1L);
        LocalDateTime now = LocalDateTime.now();
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request("闪促", now.minusHours(1), now.plusDays(1), 1, 1002L, "1299.00")));
        assertEquals("活动名称已存在", ex.getMessage());
    }

    @Test
    void createRejectsEndTimeInPast() {
        LocalDateTime now = LocalDateTime.now();
        BizException ex = assertThrows(BizException.class, () -> service.create(
                request("闪促", now.minusDays(2), now.minusDays(1), 1, 1002L, "1299.00")));
        assertEquals("结束时间必须晚于当前时间", ex.getMessage());
    }

    @Test
    void createRejectsDuplicatedSkuInOneRequest() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectCount(any())).thenReturn(0L);
        when(skuMapper.selectById(1002L)).thenReturn(sku(1002L, 101L, "星辰 A3 青春版 128G", "1499.00"));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setStatus(1);
        when(spuMapper.selectById(101L)).thenReturn(spu);
        FlashSaleRequest request = request("闪促", now.minusHours(1), now.plusDays(1), 1, 1002L, "1299.00");
        request.setItems(List.of(request.getItems().get(0), request.getItems().get(0)));
        BizException ex = assertThrows(BizException.class, () -> service.create(request));
        assertEquals("同一活动的商品规格不能重复", ex.getMessage());
    }

    @Test
    void createInsertsSaleAndItems() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectCount(any())).thenReturn(0L);
        when(skuMapper.selectById(1002L)).thenReturn(sku(1002L, 101L, "星辰 A3 青春版 128G", "1499.00"));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setStatus(1);
        when(spuMapper.selectById(101L)).thenReturn(spu);
        org.mockito.Mockito.doAnswer(invocation -> {
            FlashSale entity = invocation.getArgument(0);
            entity.setId(7L);
            return 1;
        }).when(flashSaleMapper).insert(any(FlashSale.class));

        Long id = service.create(request("闪促", now.minusHours(1), now.plusDays(1), 1, 1002L, "1299.00"));
        assertEquals(7L, id);
        verify(itemMapper).insert(any(FlashSaleItem.class));
    }

    @Test
    void enableRejectsOverlappingSkuWindow() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectById(5L)).thenReturn(
                sale(5L, "待开启", now.minusHours(1), now.plusDays(1), 0));
        when(flashSaleMapper.selectList(any())).thenReturn(
                List.of(sale(6L, "进行中活动", now.minusHours(1), now.plusDays(1), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L, 5L, 1002L, "1299.00"), item(2L, 6L, 1002L, "1199.00")));

        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(5L, 1));
        assertTrue(ex.getMessage().contains("进行中活动"));
    }

    @Test
    void disableNeverChecksOverlap() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectById(5L)).thenReturn(
                sale(5L, "进行中活动", now.minusHours(1), now.plusDays(1), 1));
        service.updateStatus(5L, 0);
        verify(flashSaleMapper).updateById(any(FlashSale.class));
    }

    // ---------- 列表与编辑（M37-3 补齐） ----------

    @Test
    void mallListReturnsEmptyWhenNoActiveSale() {
        assertTrue(service.mallList().isEmpty());
    }

    @Test
    void mallListSkipsSaleWithoutItemsAndBuildsViews() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectList(any())).thenReturn(List.of(
                sale(1L, "空活动", now.minusHours(1), now.plusHours(1), 1),
                sale(2L, "有货", now.minusHours(1), now.plusHours(1), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L, 2L, 1002L, "1299.00")));
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(sku(1002L, 101L, "星辰 A3", "1499.00")));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setName("星辰手机");
        spu.setStatus(1);
        when(spuMapper.selectBatchIds(any())).thenReturn(List.of(spu));

        List<Map<String, Object>> list = service.mallList();

        assertEquals(1, list.size());
        Map<String, Object> sale = list.get(0);
        assertEquals("有货", sale.get("name"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) sale.get("items");
        assertEquals("星辰 A3", items.get(0).get("skuName"));
        assertEquals("星辰手机", items.get(0).get("spuName"));
        assertEquals(new BigDecimal("1299.00"), items.get(0).get("promoPrice"));
    }

    @Test
    void adminListFiltersByState() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectList(any())).thenReturn(List.of(
                sale(1L, "进行中", now.minusHours(1), now.plusHours(1), 1),
                sale(2L, "已停用", now.minusHours(1), now.plusHours(1), 0),
                sale(3L, "未开始", now.plusDays(1), now.plusDays(2), 1),
                sale(4L, "已结束", now.minusDays(2), now.minusDays(1), 1)));

        assertEquals(List.of("running"), names(service.adminList(null, "running")));
        assertEquals(List.of("disabled"), names(service.adminList(null, "disabled")));
        assertEquals(List.of("upcoming"), names(service.adminList(null, "upcoming")));
        assertEquals(List.of("ended"), names(service.adminList(null, "ended")));
        assertEquals(4, service.adminList(null, null).size());
        assertEquals(4, service.adminList(null, " ").size());
    }

    @Test
    void adminListReturnsEmptyWhenNothingConfigured() {
        assertTrue(service.adminList(1, "running").isEmpty());
    }

    @Test
    void updateRejectsMissingSale() {
        when(flashSaleMapper.selectById(99L)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.update(99L,
                request("闪促", LocalDateTime.now(), LocalDateTime.now().plusDays(1), 1, 1002L, "1.00")));
        assertTrue(ex.getMessage().contains("活动不存在"));
    }

    @Test
    void updateReplacesItemsInPlace() {
        LocalDateTime now = LocalDateTime.now();
        when(flashSaleMapper.selectById(5L)).thenReturn(sale(5L, "旧名", now.minusHours(1), now.plusHours(1), 1));
        when(skuMapper.selectById(1002L)).thenReturn(sku(1002L, 101L, "星辰 A3", "1499.00"));
        Spu spu = new Spu();
        spu.setId(101L);
        spu.setStatus(1);
        when(spuMapper.selectById(101L)).thenReturn(spu);

        service.update(5L, request("新名", now.minusHours(1), now.plusDays(1), 0, 1002L, "1299.00"));

        verify(flashSaleMapper).updateById(any(FlashSale.class));
        verify(itemMapper).delete(any());
        verify(itemMapper).insert(any(FlashSaleItem.class));
    }

    @Test
    void updateStatusRejectsIllegalValue() {
        assertTrue(assertThrows(BizException.class, () -> service.updateStatus(5L, null))
                .getMessage().contains("启停状态不合法"));
        assertTrue(assertThrows(BizException.class, () -> service.updateStatus(5L, 2))
                .getMessage().contains("启停状态不合法"));
    }

    @Test
    void updateStatusRejectsMissingSale() {
        when(flashSaleMapper.selectById(99L)).thenReturn(null);
        assertTrue(assertThrows(BizException.class, () -> service.updateStatus(99L, 1))
                .getMessage().contains("活动不存在"));
    }

    // ---------- 启用活动读缓存（M48-2） ----------

    @Test
    void pricesOfReusesEnabledSaleCache() {
        LocalDateTime now = LocalDateTime.now(clock);
        when(flashSaleMapper.selectList(any())).thenReturn(List.of(sale(1L, "闪促", now.minusHours(1), now.plusHours(1), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L, 1L, 1002L, "1299.00")));

        service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));
        FlashSaleService.FlashPrice second = service.pricesOf(Map.of(1002L, new BigDecimal("1499.00"))).get(1002L);

        // 活动表只查一次；活动名称与时间窗直接取自缓存，不再 selectBatchIds
        verify(flashSaleMapper, times(1)).selectList(any());
        verify(flashSaleMapper, never()).selectBatchIds(any());
        assertTrue(second.active());
        assertEquals("闪促", second.saleName());
    }

    @Test
    void differentTenantsLoadOnceEach() {
        TenantContext.run(7L, () -> service.pricesOf(Map.of(1002L, new BigDecimal("1499.00"))));
        service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));

        verify(flashSaleMapper, times(2)).selectList(any());
    }

    @Test
    void cacheExpiresAfterTtlAndReloadsSales() {
        service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));
        clock.plusSeconds(31);
        service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));

        verify(flashSaleMapper, times(2)).selectList(any());
    }

    @Test
    void writePathsInvalidateSaleCache() {
        LocalDateTime now = LocalDateTime.now(clock);
        service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));
        when(flashSaleMapper.selectById(5L)).thenReturn(sale(5L, "进行中", now.minusHours(1), now.plusHours(1), 1));

        service.updateStatus(5L, 0);
        service.pricesOf(Map.of(1002L, new BigDecimal("1499.00")));

        verify(flashSaleMapper, times(2)).selectList(any());
    }

    @Test
    void cachedUpcomingSaleStartsOnTimeWithoutReload() {
        LocalDateTime now = LocalDateTime.now(clock);
        // 缓存里带一条「10 秒后才开始」的活动：缓存的是启用集合，不是生效集合
        when(flashSaleMapper.selectList(any())).thenReturn(
                List.of(sale(1L, "即将开始", now.plusSeconds(10), now.plusHours(1), 1)));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L, 1L, 1002L, "1299.00")));

        FlashSaleService.FlashPrice before = service.pricesOf(Map.of(1002L, new BigDecimal("1499.00"))).get(1002L);
        assertFalse(before.active());
        assertEquals(new BigDecimal("1499.00"), before.price());

        clock.plusSeconds(15);
        FlashSaleService.FlashPrice after = service.pricesOf(Map.of(1002L, new BigDecimal("1499.00"))).get(1002L);

        assertTrue(after.active());
        assertEquals(new BigDecimal("1299.00"), after.price());
        // 仍在 30 秒 TTL 内，一次库都没多查——到点生效靠内存时间窗判定
        verify(flashSaleMapper, times(1)).selectList(any());
    }

    /** 可前移的时钟：验证 TTL 与时间窗都不用真等。 */
    private static final class MutableClock extends Clock {

        private final ZoneId zone = ZoneId.systemDefault();
        private volatile Instant instant;

        private MutableClock(Instant start) {
            this.instant = start;
        }

        private void plusSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        private long nowMillis() {
            return instant.toEpochMilli();
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId ignored) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private static List<Object> names(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> row.get("state")).toList();
    }
}
