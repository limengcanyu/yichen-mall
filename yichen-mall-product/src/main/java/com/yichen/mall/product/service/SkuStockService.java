package com.yichen.mall.product.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SkuStockRequest;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * SKU 可用库存调整。
 *
 * <p>只改 {@code stock}，不动 {@code locked_stock}：已锁定在途的货不属于可售库存。
 * 增减走条件 UPDATE 原子执行，避免与下单/取消回补并发时丢失更新或扣成负数。
 */
@Service
public class SkuStockService {

    private final SkuMapper skuMapper;
    private final StockLogService stockLogService;

    public SkuStockService(SkuMapper skuMapper, StockLogService stockLogService) {
        this.skuMapper = skuMapper;
        this.stockLogService = stockLogService;
    }

    public Map<String, Object> adjust(Long skuId, SkuStockRequest request) {
        Sku sku = skuMapper.selectById(skuId);
        if (sku == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在");
        }
        int stockBefore = sku.getStock() == null ? 0 : sku.getStock();
        boolean setMode = SkuStockRequest.MODE_SET.equals(request.getMode());
        int value = request.getValue();
        if (setMode && value < 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "库存不能为负数");
        }
        int affected = setMode
                ? skuMapper.setStock(skuId, value)
                : skuMapper.adjustStock(skuId, value);
        if (affected == 0) {
            Sku latest = skuMapper.selectById(skuId);
            int current = latest == null || latest.getStock() == null ? 0 : latest.getStock();
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "库存不足，当前可用 " + current);
        }
        Sku latest = skuMapper.selectById(skuId);
        int stockAfterValue = latest == null || latest.getStock() == null ? 0 : latest.getStock();
        int delta = stockAfterValue - stockBefore;
        stockLogService.record(skuId, StockLogType.ADJUST, delta, 0, null, "admin",
                (setMode ? "盘点覆盖为 " : "增减 ") + value);
        Map<String, Object> result = new HashMap<>();
        result.put("id", skuId);
        result.put("stock", latest == null ? null : latest.getStock());
        result.put("lockedStock", latest == null ? null : latest.getLockedStock());
        return result;
    }
}
