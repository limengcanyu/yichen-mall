package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存调整：绝对值覆盖、增量补货、扣成负数拒绝、SKU 不存在。
 */
class SkuStockServiceTest {

    private SkuMapper skuMapper;
    private SkuStockService service;

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        service = new SkuStockService(skuMapper, mock(StockLogService.class));
    }

    @Test
    void setModeOverwritesStock() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 40), sku(11L, 100));
        when(skuMapper.setStock(11L, 100)).thenReturn(1);

        Map<String, Object> result = service.adjust(11L, request("SET", 100));

        assertEquals(100, result.get("stock"));
        verify(skuMapper).setStock(11L, 100);
        verify(skuMapper, never()).adjustStock(11L, 100);
    }

    @Test
    void deltaModeReplenishes() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 40), sku(11L, 90));
        when(skuMapper.adjustStock(11L, 50)).thenReturn(1);

        Map<String, Object> result = service.adjust(11L, request("DELTA", 50));

        assertEquals(90, result.get("stock"));
        assertEquals(5, result.get("lockedStock"));
    }

    @Test
    void deltaModeAllowsReachingZero() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 40), sku(11L, 0));
        when(skuMapper.adjustStock(11L, -40)).thenReturn(1);

        assertEquals(0, service.adjust(11L, request("DELTA", -40)).get("stock"));
    }

    @Test
    void deltaModeRejectsNegativeResult() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 12), sku(11L, 12));
        when(skuMapper.adjustStock(11L, -20)).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.adjust(11L, request("DELTA", -20)));

        assertTrue(ex.getMessage().contains("库存不足，当前可用 12"));
    }

    @Test
    void setModeRejectsNegativeValue() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 12));

        BizException ex = assertThrows(BizException.class,
                () -> service.adjust(11L, request("SET", -1)));

        assertEquals(400, ex.getCode());
        verify(skuMapper, never()).setStock(11L, -1);
    }

    @Test
    void missingSkuIsNotFound() {
        when(skuMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.adjust(9L, request("DELTA", 1)));

        assertEquals(404, ex.getCode());
    }

    private SkuStockRequest request(String mode, int value) {
        SkuStockRequest request = new SkuStockRequest();
        request.setMode(mode);
        request.setValue(value);
        return request;
    }

    private Sku sku(Long id, int stock) {
        Sku sku = new Sku();
        sku.setId(id);
        sku.setStock(stock);
        sku.setLockedStock(5);
        return sku;
    }
}
