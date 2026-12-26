package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SKU 采购成本价单测（M61）：三态语义（null/0 清空、正数设置）、校验边界、0 行回查。
 */
class SkuCostServiceTest {

    private SkuMapper skuMapper;
    private SkuCostService service;

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        service = new SkuCostService(skuMapper);
    }

    @Test
    void changeSetsCostAndReturnsNormalizedValue() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L));
        when(skuMapper.updateCostPrice(eq(1000L), any())).thenReturn(1);

        SkuCostService.CostChange change = service.change(1000L, new BigDecimal("88.5"));

        assertEquals(1000L, change.skuId());
        assertEquals("SP000100-1000", change.skuNo());
        assertEquals(new BigDecimal("88.50"), change.costPrice());
        verify(skuMapper).updateCostPrice(1000L, new BigDecimal("88.50"));
    }

    @Test
    void changeWithZeroClearsCost() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L));
        when(skuMapper.updateCostPrice(eq(1000L), any())).thenReturn(1);

        SkuCostService.CostChange change = service.change(1000L, BigDecimal.ZERO);

        // 清空写的是 NULL，不是 0：0 元的成本价不存在
        assertNull(change.costPrice());
        verify(skuMapper).updateCostPrice(1000L, null);
    }

    @Test
    void changeWithNullClearsCost() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L));
        when(skuMapper.updateCostPrice(eq(1000L), any())).thenReturn(1);

        assertNull(service.change(1000L, null).costPrice());
        verify(skuMapper).updateCostPrice(1000L, null);
    }

    @Test
    void changeRejectsMissingSku() {
        BizException ex = assertThrows(BizException.class,
                () -> service.change(9L, new BigDecimal("1.00")));

        assertEquals("SKU 不存在：9", ex.getMessage());
        verify(skuMapper, never()).updateCostPrice(any(), any());
    }

    @Test
    void changeThrowsNotFoundWhenRowDisappearedAfterZeroAffected() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L)).thenReturn(null);
        when(skuMapper.updateCostPrice(eq(1000L), any())).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.change(1000L, new BigDecimal("10.00")));

        assertEquals("SKU 不存在：1000", ex.getMessage());
    }

    @Test
    void changeReportsRetryWhenRowStillExistsButUpdateMissed() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L));
        when(skuMapper.updateCostPrice(eq(1000L), any())).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.change(1000L, new BigDecimal("10.00")));

        assertEquals("设置成本价失败，请重试", ex.getMessage());
    }

    // ---------- 归一 ----------

    @Test
    void normalizeMapsNullAndZeroToNull() {
        assertNull(SkuCostService.normalize(null));
        assertNull(SkuCostService.normalize(BigDecimal.ZERO));
        assertNull(SkuCostService.normalize(new BigDecimal("0.00")));
    }

    @Test
    void normalizeScalesToTwoDecimals() {
        assertEquals(new BigDecimal("88.00"), SkuCostService.normalize(new BigDecimal("88")));
        assertEquals(new BigDecimal("88.50"), SkuCostService.normalize(new BigDecimal("88.5")));
        assertEquals(new BigDecimal("0.01"), SkuCostService.normalize(new BigDecimal("0.01")));
    }

    @Test
    void normalizeRejectsNegative() {
        BizException ex = assertThrows(BizException.class,
                () -> SkuCostService.normalize(new BigDecimal("-0.01")));

        assertEquals("成本价必须大于 0", ex.getMessage());
    }

    @Test
    void normalizeRejectsMoreThanTwoDecimalsWithoutRounding() {
        BizException ex = assertThrows(BizException.class,
                () -> SkuCostService.normalize(new BigDecimal("88.505")));

        assertEquals("成本价最多两位小数：88.505", ex.getMessage());
    }

    @Test
    void normalizeRejectsBeyondColumnWidth() {
        BizException ex = assertThrows(BizException.class,
                () -> SkuCostService.normalize(new BigDecimal("100000000.00")));

        assertEquals("成本价不能超过 99999999.99", ex.getMessage());
        assertEquals(new BigDecimal("99999999.99"),
                SkuCostService.normalize(new BigDecimal("99999999.99")));
    }

    @Test
    void normalizeAcceptsScientificNotationWithInScale() {
        // 1E+2 的 scale 为 -2，stripTrailingZeros 后仍是整数，不能被误判成「超过两位小数」
        assertEquals(new BigDecimal("100.00"), SkuCostService.normalize(new BigDecimal("1E+2")));
    }

    private static Sku sku(Long id) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSkuNo("SP000100-1000");
        sku.setName("星河银 12GB+512GB");
        sku.setPrice(new BigDecimal("1299.00"));
        assertTrue(sku.getCostPrice() == null);
        return sku;
    }
}
