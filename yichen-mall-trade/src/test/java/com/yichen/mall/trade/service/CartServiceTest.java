package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.dto.CartItemRequest;
import com.yichen.mall.framework.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 购物车单测：覆盖 30 天滑动过期（每次读写续期）与失效商品清理。
 *
 * <p>Redis 连接属于集成行为，这里用 mock 锁定「TTL 必须随写操作刷新」这条约束，
 * 防止后续改动把购物车变回永不过期的内存泄漏。
 */
class CartServiceTest {

    private static final Long USER_ID = 5L;
    /** M40 起购物车 key 带租户段：平台自营为 yichen:cart:0:{userId}。 */
    private static final String KEY = "yichen:cart:0:5";
    /** M40 之前的无租户 key，仅用于平台自营的一次性迁移。 */
    private static final String LEGACY_KEY = "yichen:cart:5";
    private static final Duration TTL = Duration.ofDays(30);

    private StringRedisTemplate redisTemplate;
    private HashOperations<String, Object, Object> hashOps;
    private SkuMapper skuMapper;
    private CartService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        hashOps = mock(HashOperations.class);
        skuMapper = mock(SkuMapper.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        com.yichen.mall.product.service.FlashSaleService flashSaleService =
                mock(com.yichen.mall.product.service.FlashSaleService.class);
        when(flashSaleService.pricesOf(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Map.of());
        service = new CartService(redisTemplate, skuMapper, mock(SpuMapper.class), flashSaleService);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private CartItemRequest request(Long skuId, int quantity) {
        CartItemRequest request = new CartItemRequest();
        request.setSkuId(skuId);
        request.setQuantity(quantity);
        return request;
    }

    private Sku sku(long id, int status) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(200L);
        sku.setName("SKU-" + id);
        sku.setPrice(new BigDecimal("19.90"));
        sku.setStatus(status);
        return sku;
    }

    @Test
    void addRefreshesTtl() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 1));

        service.add(USER_ID, request(11L, 2));

        verify(hashOps).increment(KEY, "11", 2L);
        verify(redisTemplate).expire(KEY, TTL);
    }

    @Test
    void addRejectsOfflineSkuWithoutTouchingRedisHash() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 0));

        assertThrows(BizException.class, () -> service.add(USER_ID, request(11L, 1)));

        verify(hashOps, never()).increment(KEY, "11", 1L);
        verify(redisTemplate, never()).expire(KEY, TTL);
    }

    @Test
    void updateAndRemoveRefreshTtl() {
        service.updateQuantity(USER_ID, 11L, 3);
        service.remove(USER_ID, 11L);

        verify(hashOps).put(KEY, "11", "3");
        verify(hashOps).delete(KEY, "11");
        verify(redisTemplate, times(2)).expire(KEY, TTL);
    }

    @Test
    void removeItemsRefreshesTtl() {
        service.removeItems(USER_ID, List.of(11L, 12L));

        verify(hashOps).delete(KEY, "11", "12");
        verify(redisTemplate).expire(KEY, TTL);
    }

    @Test
    void mergeRefreshesTargetTtlAndDeletesSource() {
        Map<Object, Object> entries = new HashMap<>();
        entries.put("11", "2");
        when(hashOps.entries("yichen:cart:0:-5")).thenReturn(entries);

        int merged = service.merge(-5L, USER_ID);

        assertEquals(1, merged);
        verify(hashOps).increment(KEY, "11", 2L);
        verify(redisTemplate).expire(KEY, TTL);
        verify(redisTemplate).delete("yichen:cart:0:-5");
    }

    @Test
    void mergeRejectsNonGuestSource() {
        assertEquals(0, service.merge(5L, 6L));
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void clearDeletesKeyWithoutTtl() {
        service.clear(USER_ID);

        verify(redisTemplate).delete(KEY);
        verify(redisTemplate, never()).expire(KEY, TTL);
    }

    @Test
    void emptyCartDoesNotRefreshTtl() {
        when(hashOps.entries(KEY)).thenReturn(Map.of());

        assertTrue(service.list(USER_ID).isEmpty());

        verify(redisTemplate, never()).expire(KEY, TTL);
    }

    @Test
    void listKeepsOfflineSkuAsInvalid() {
        Map<Object, Object> entries = new HashMap<>();
        entries.put("11", "2");
        when(hashOps.entries(KEY)).thenReturn(entries);
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of(sku(11L, 0)));

        List<Map<String, Object>> lines = service.list(USER_ID);

        assertEquals(1, lines.size());
        assertEquals(true, lines.get(0).get("invalid"));
        assertEquals("商品已下架", lines.get(0).get("invalidReason"));
        assertEquals(2, lines.get(0).get("quantity"));
        verify(hashOps, never()).delete(any(), any());
        verify(redisTemplate).expire(KEY, TTL);
    }

    @Test
    void listMarksMissingSkuAsInvalid() {
        Map<Object, Object> entries = new HashMap<>();
        entries.put("11", "1");
        when(hashOps.entries(KEY)).thenReturn(entries);
        when(skuMapper.selectBatchIds(any())).thenReturn(List.of());

        List<Map<String, Object>> lines = service.list(USER_ID);

        assertEquals(1, lines.size());
        assertEquals(true, lines.get(0).get("invalid"));
        assertEquals("商品已不存在", lines.get(0).get("invalidReason"));
        assertEquals(BigDecimal.ZERO, lines.get(0).get("price"));
    }

    @Test
    void clearInvalidRemovesOnlyOfflineSku() {
        Map<Object, Object> entries = new HashMap<>();
        entries.put("11", "1");
        entries.put("12", "3");
        when(hashOps.entries(KEY)).thenReturn(entries);
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 0));
        when(skuMapper.selectById(12L)).thenReturn(sku(12L, 1));

        assertEquals(1, service.clearInvalid(USER_ID));

        verify(hashOps).delete(KEY, "11");
        verify(redisTemplate).expire(KEY, TTL);
    }

    @Test
    void legacyCartRenamedIntoPlatformKey() {
        when(redisTemplate.hasKey(LEGACY_KEY)).thenReturn(true);
        when(redisTemplate.renameIfAbsent(LEGACY_KEY, KEY)).thenReturn(true);

        service.list(USER_ID);

        verify(redisTemplate).renameIfAbsent(LEGACY_KEY, KEY);
        verify(redisTemplate, never()).delete(LEGACY_KEY);
        verify(hashOps).entries(KEY);
    }

    @Test
    void legacyCartMergedWhenPlatformKeyAlreadyExists() {
        Map<Object, Object> legacyEntries = new HashMap<>();
        legacyEntries.put("11", "2");
        when(redisTemplate.hasKey(LEGACY_KEY)).thenReturn(true);
        when(redisTemplate.renameIfAbsent(LEGACY_KEY, KEY)).thenReturn(false);
        when(hashOps.entries(LEGACY_KEY)).thenReturn(legacyEntries);

        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 1));

        service.add(USER_ID, request(11L, 1));

        verify(hashOps).increment(KEY, "11", 2L);
        verify(redisTemplate).delete(LEGACY_KEY);
    }

    @Test
    void shopTenantNeverReadsLegacyCart() {
        TenantContext.setTenantId(2L);
        String shopKey = "yichen:cart:2:5";
        when(hashOps.entries(shopKey)).thenReturn(Map.of());

        assertTrue(service.list(USER_ID).isEmpty());

        verify(redisTemplate, never()).hasKey(LEGACY_KEY);
        verify(redisTemplate, never()).renameIfAbsent(LEGACY_KEY, shopKey);
    }

    @Test
    void clearInvalidNoopWhenAllValid() {
        Map<Object, Object> entries = new HashMap<>();
        entries.put("12", "1");
        when(hashOps.entries(KEY)).thenReturn(entries);
        when(skuMapper.selectById(12L)).thenReturn(sku(12L, 1));

        assertEquals(0, service.clearInvalid(USER_ID));

        verify(hashOps, never()).delete(any(), any());
        verify(redisTemplate, never()).expire(KEY, TTL);
    }
}
