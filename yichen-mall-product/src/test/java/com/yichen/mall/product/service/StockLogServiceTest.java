package com.yichen.mall.product.service;

import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.StockLog;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.StockLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 库存流水：回填变更后余量、SKU 不存在时跳过、写入异常不影响调用方。
 */
class StockLogServiceTest {

    private StockLogMapper stockLogMapper;
    private SkuMapper skuMapper;
    private StockLogService service;

    @BeforeEach
    void setUp() {
        stockLogMapper = mock(StockLogMapper.class);
        skuMapper = mock(SkuMapper.class);
        service = new StockLogService(stockLogMapper, skuMapper);
    }

    private Sku sku() {
        Sku sku = new Sku();
        sku.setId(7L);
        sku.setSpuId(3L);
        sku.setStock(18);
        sku.setLockedStock(2);
        return sku;
    }

    @Test
    void recordFillsSnapshotAndDeltas() {
        when(skuMapper.selectById(7L)).thenReturn(sku());

        service.record(7L, StockLogType.LOCK, -2, 2, "O202612170001", "user:9", "下单锁定库存");

        ArgumentCaptor<StockLog> captor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(captor.capture());
        StockLog entry = captor.getValue();
        assertEquals(7L, entry.getSkuId());
        assertEquals(3L, entry.getSpuId(), "spuId 应从 SKU 回填");
        assertEquals(StockLogType.LOCK.getCode(), entry.getChangeType());
        assertEquals(-2, entry.getChangeQty());
        assertEquals(2, entry.getLockedQty());
        assertEquals(18, entry.getStockAfter());
        assertEquals(2, entry.getLockedStockAfter());
        assertEquals("O202612170001", entry.getOrderNo());
        assertEquals(0L, entry.getTenantId());
    }

    @Test
    void recordSkipsWhenSkuMissing() {
        when(skuMapper.selectById(7L)).thenReturn(null);

        service.record(7L, StockLogType.PAY, 0, -1, "O1", "pay:9", null);

        verify(stockLogMapper, never()).insert(any(StockLog.class));
    }

    @Test
    void recordSwallowsWriteFailure() {
        when(skuMapper.selectById(7L)).thenReturn(sku());
        when(stockLogMapper.insert(any(StockLog.class))).thenThrow(new IllegalStateException("db down"));

        // 不抛异常：日志是旁路，不能把下单拖失败
        service.record(7L, StockLogType.RELEASE, 1, -1, "O1", "system:timeout", null);
    }
}
