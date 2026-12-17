package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.StockLog;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.StockLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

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

    @Test
    @SuppressWarnings("unchecked")
    void pageMapsFieldsAndClampsSize() {
        StockLog entry = new StockLog();
        entry.setId(11L);
        entry.setSkuId(7L);
        entry.setSpuId(3L);
        entry.setChangeType(StockLogType.PAY.getCode());
        entry.setChangeQty(0);
        entry.setLockedQty(-2);
        entry.setStockAfter(16);
        entry.setLockedStockAfter(0);
        entry.setOrderNo("O202612170001");
        entry.setOperator("pay:9");
        entry.setRemark("支付成功扣减库存");
        Page<StockLog> page = new Page<>();
        page.setRecords(List.of(entry));
        page.setTotal(1);
        when(stockLogMapper.selectPage(any(Page.class), any())).thenReturn(page);

        var result = service.page(null, null, StockLogType.PAY.getCode(), -1, 10_000);

        assertEquals(1L, result.getTotal());
        Map<String, Object> row = result.getRecords().get(0);
        assertEquals(StockLogType.PAY.getCode(), row.get("changeType"));
        assertEquals(-2, row.get("lockedQty"));
        assertEquals(16, row.get("stockAfter"));
        assertEquals("pay:9", row.get("operator"));
        ArgumentCaptor<Page<StockLog>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(stockLogMapper).selectPage(pageCaptor.capture(), any());
        assertEquals(1L, pageCaptor.getValue().getCurrent(), "页码下限为 1");
        assertEquals(100L, pageCaptor.getValue().getSize(), "每页上限 100");
    }
}
