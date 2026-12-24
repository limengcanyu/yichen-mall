package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SKU 改价单测（M50）：覆盖语义、价格归一规则、0 行回查。
 */
class SkuPriceServiceTest {

    private SkuMapper skuMapper;
    private SkuPriceService service;

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        service = new SkuPriceService(skuMapper);
    }

    @Test
    void changeWritesTargetPriceAndReturnsBothSides() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L, "1999.00"));
        when(skuMapper.updatePrice(eq(1000L), any())).thenReturn(1);

        SkuPriceService.PriceChange change = service.change(1000L, new BigDecimal("1888.5"));

        assertEquals("SP000100-1000", change.skuNo());
        assertEquals(0, new BigDecimal("1999.00").compareTo(change.priceBefore()));
        assertEquals(0, new BigDecimal("1888.50").compareTo(change.priceAfter()));
        verify(skuMapper).updatePrice(1000L, new BigDecimal("1888.50"));
    }

    @Test
    void normalizeKeepsTwoScaleAndAcceptsInteger() {
        assertEquals(new BigDecimal("1999.00"), SkuPriceService.normalize(new BigDecimal("1999")));
        assertEquals(new BigDecimal("19.90"), SkuPriceService.normalize(new BigDecimal("19.9")));
    }

    @Test
    void normalizeRejectsZeroAndNegative() {
        BizException zero = assertThrows(BizException.class,
                () -> SkuPriceService.normalize(BigDecimal.ZERO));
        assertTrue(zero.getMessage().contains("必须大于 0"));
        BizException negative = assertThrows(BizException.class,
                () -> SkuPriceService.normalize(new BigDecimal("-1")));
        assertTrue(negative.getMessage().contains("必须大于 0"));
    }

    @Test
    void normalizeRejectsThreeDecimalsInsteadOfRounding() {
        BizException e = assertThrows(BizException.class,
                () -> SkuPriceService.normalize(new BigDecimal("19.999")));
        assertTrue(e.getMessage().contains("最多两位小数"));
    }

    @Test
    void normalizeRejectsOverColumnLimit() {
        BizException e = assertThrows(BizException.class,
                () -> SkuPriceService.normalize(new BigDecimal("100000000")));
        assertTrue(e.getMessage().contains("99999999.99"));
    }

    @Test
    void normalizeRejectsNull() {
        BizException e = assertThrows(BizException.class, () -> SkuPriceService.normalize(null));
        assertTrue(e.getMessage().contains("不能为空"));
    }

    @Test
    void changeFailsWhenSkuMissing() {
        when(skuMapper.selectById(1L)).thenReturn(null);

        BizException e = assertThrows(BizException.class, () -> service.change(1L, new BigDecimal("10")));

        assertTrue(e.getMessage().contains("SKU 不存在"));
        verify(skuMapper, never()).updatePrice(any(), any());
    }

    @Test
    void changeRejectsInvalidPriceBeforeTouchingDatabase() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L, "1999.00"));

        assertThrows(BizException.class, () -> service.change(1000L, new BigDecimal("0.001")));

        verify(skuMapper, never()).updatePrice(any(), any());
    }

    @Test
    void changeReportsRetryWhenRowVanishedAfterUpdate() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L, "1999.00"), sku(1000L, "1999.00"));
        when(skuMapper.updatePrice(eq(1000L), any())).thenReturn(0);

        BizException e = assertThrows(BizException.class, () -> service.change(1000L, new BigDecimal("1800")));

        assertTrue(e.getMessage().contains("改价失败"));
    }

    @Test
    void changeReportsMissingWhenRowDeletedBetweenSelectAndUpdate() {
        when(skuMapper.selectById(1000L)).thenReturn(sku(1000L, "1999.00"), (Sku) null);
        when(skuMapper.updatePrice(eq(1000L), any())).thenReturn(0);

        BizException e = assertThrows(BizException.class, () -> service.change(1000L, new BigDecimal("1800")));

        assertTrue(e.getMessage().contains("SKU 不存在"));
    }

    private static Sku sku(Long id, String price) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setSpuId(100L);
        sku.setSkuNo("SP000100-1000");
        sku.setName("曜石黑 8GB+256GB");
        sku.setPrice(new BigDecimal(price));
        return sku;
    }
}
