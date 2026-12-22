package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.StockLog;
import com.yichen.mall.product.enums.StockLogType;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.StockLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存流水：每次库存变动记一行，便于追溯「货去哪了」。
 *
 * <p>写日志失败不阻断主流程：库存正确性优先，日志属于旁路审计，
 * 异常只打 warn，绝不把下单/支付拖失败。
 */
@Service
public class StockLogService {

    private static final Logger log = LoggerFactory.getLogger(StockLogService.class);
    private static final long DEFAULT_PAGE_SIZE = 20L;

    private final StockLogMapper stockLogMapper;
    private final SkuMapper skuMapper;

    public StockLogService(StockLogMapper stockLogMapper, SkuMapper skuMapper) {
        this.stockLogMapper = stockLogMapper;
        this.skuMapper = skuMapper;
    }

    /**
     * 记录一条库存变动。
     *
     * @param skuId      SKU
     * @param type       变更类型
     * @param changeQty  可用库存增量（有符号）
     * @param lockedQty  锁定库存增量（有符号）
     * @param orderNo    关联订单号，人工调整可为空
     * @param operator   操作人（userId / system:timeout / 管理员名）
     * @param remark     备注
     */
    public void record(Long skuId, StockLogType type, int changeQty, int lockedQty,
                       String orderNo, String operator, String remark) {
        try {
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null) {
                return;
            }
            StockLog entry = new StockLog();
            entry.setTenantId(TenantContext.getTenantId());
            entry.setSkuId(skuId);
            entry.setSpuId(sku.getSpuId());
            entry.setChangeType(type.getCode());
            entry.setChangeQty(changeQty);
            entry.setLockedQty(lockedQty);
            entry.setStockAfter(sku.getStock());
            entry.setLockedStockAfter(sku.getLockedStock());
            entry.setOrderNo(orderNo);
            entry.setOperator(operator);
            entry.setRemark(remark);
            stockLogMapper.insert(entry);
        } catch (RuntimeException e) {
            log.warn("库存流水写入失败（不影响主流程）：skuId={}, type={}, err={}",
                    skuId, type, e.toString());
        }
    }

    /** 管理端分页查询：可按 SKU、订单号或变更类型过滤，按 id 倒序。 */
    public PageResult<Map<String, Object>> page(Long skuId, String orderNo, Integer changeType,
                                                long pageNo, long pageSize) {
        LambdaQueryWrapper<StockLog> wrapper = new LambdaQueryWrapper<StockLog>()
                .eq(skuId != null, StockLog::getSkuId, skuId)
                .eq(orderNo != null && !orderNo.isBlank(), StockLog::getOrderNo, orderNo)
                .eq(changeType != null, StockLog::getChangeType, changeType)
                .orderByDesc(StockLog::getId);
        Page<StockLog> page = stockLogMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap).toList();
        return PageResult.of(page.getTotal(), records);
    }

    private Map<String, Object> toMap(StockLog entry) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", entry.getId());
        map.put("skuId", entry.getSkuId());
        map.put("spuId", entry.getSpuId());
        map.put("changeType", entry.getChangeType());
        map.put("changeQty", entry.getChangeQty());
        map.put("lockedQty", entry.getLockedQty());
        map.put("stockAfter", entry.getStockAfter());
        map.put("lockedStockAfter", entry.getLockedStockAfter());
        map.put("orderNo", entry.getOrderNo());
        map.put("operator", entry.getOperator());
        map.put("remark", entry.getRemark());
        map.put("createdAt", entry.getCreatedAt());
        return map;
    }
}
