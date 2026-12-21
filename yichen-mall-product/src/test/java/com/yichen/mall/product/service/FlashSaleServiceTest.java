package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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
        service = new FlashSaleService(flashSaleMapper, itemMapper, skuMapper, spuMapper);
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
}
