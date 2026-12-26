package com.yichen.mall.product.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存调整：绝对值覆盖、增量补货、扣成负数拒绝、SKU 不存在。
 */
class SkuStockServiceTest {

    private SkuMapper skuMapper;
    private StockLogService stockLogService;
    private SkuStockService service;

    @BeforeEach
    void setUp() {
        skuMapper = mock(SkuMapper.class);
        stockLogService = mock(StockLogService.class);
        service = new SkuStockService(skuMapper, stockLogService);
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

    // ---------- M56 采购入库 ----------

    @Test
    void receiveAddsStockAndWritesPurchaseInLog() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 40), sku(11L, 52));
        when(skuMapper.adjustStock(11L, 12)).thenReturn(1);

        int stock = service.receive(11L, 12, "RP20261225000001", "admin", "RR20261225000001");

        assertEquals(52, stock);
        verify(stockLogService).record(11L, StockLogType.PURCHASE_IN, 12, 0,
                "RP20261225000001", "admin", "RR20261225000001");
    }

    @Test
    void receiveRejectsNonPositiveQty() {
        BizException ex = assertThrows(BizException.class,
                () -> service.receive(11L, 0, "RP1", "admin", "RR1"));

        assertEquals(400, ex.getCode());
        verify(skuMapper, never()).adjustStock(11L, 0);
        verify(stockLogService, never()).record(any(), any(), anyInt(), anyInt(), any(), any(), any());
    }

    @Test
    void receiveRejectsMissingSku() {
        when(skuMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(9L, 1, "RP1", "admin", "RR1"));

        assertEquals(404, ex.getCode());
        verify(skuMapper, never()).adjustStock(9L, 1);
    }

    @Test
    void receiveRejectsWhenSkuSoftDeletedConcurrently() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 40));
        when(skuMapper.adjustStock(11L, 5)).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.receive(11L, 5, "RP1", "admin", "RR1"));

        assertTrue(ex.getMessage().contains("无法入库"));
    }

    // ---------- M62 盘点调整 ----------

    @Test
    void countAdjustMovesStockByDiffAndWritesStocktakeLog() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 40), sku(11L, 33));
        when(skuMapper.adjustStock(11L, -7)).thenReturn(1);

        service.countAdjust(11L, -7, "PC20261226000001", "admin", "破损报废");

        verify(skuMapper).adjustStock(11L, -7);
        verify(stockLogService).record(11L, StockLogType.STOCKTAKE, -7, 0,
                "PC20261226000001", "admin", "破损报废");
    }

    @Test
    void countAdjustSkipsZeroDelta() {
        service.countAdjust(11L, 0, "PC1", "admin", "盘点差异");

        verify(skuMapper, never()).adjustStock(any(), anyInt());
        verify(stockLogService, never()).record(any(), any(), anyInt(), anyInt(), any(), any(), any());
    }

    @Test
    void countAdjustRejectsWhenStockWouldGoNegative() {
        when(skuMapper.selectById(11L)).thenReturn(sku(11L, 12), sku(11L, 12));
        when(skuMapper.adjustStock(11L, -20)).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> service.countAdjust(11L, -20, "PC1", "admin", "盘点差异"));

        assertTrue(ex.getMessage().contains("盘亏调整失败，当前可用 12 件"));
        verify(stockLogService, never()).record(any(), any(), anyInt(), anyInt(), any(), any(), any());
    }

    @Test
    void countAdjustRejectsMissingSku() {
        when(skuMapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service.countAdjust(9L, 1, "PC1", "admin", "盘点差异"));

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
