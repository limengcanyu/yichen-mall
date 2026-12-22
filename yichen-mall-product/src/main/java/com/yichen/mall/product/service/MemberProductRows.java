package com.yichen.mall.product.service;

import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.dto.SpuMinPrice;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 收藏/足迹列表的商品信息拼装（M24）。
 *
 * <p>价格口径固定为「该 SPU 的最低 SKU 价」，与 {@code SpuService.MIN_PRICE_SQL} 完全一致，
 * 禁止在这里另算一套；商品被逻辑删除或下架时仍然返回行（前端置灰），不自动清理用户数据。
 */
@Component
public class MemberProductRows {

    /** 展示占位：SPU 已被删除时前端仍要有一行可点「移除」。 */
    public static final String INVALID_NAME = "商品已失效";

    private static final int STATUS_ON_SALE = 1;

    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;

    public MemberProductRows(SpuMapper spuMapper, SkuMapper skuMapper) {
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
    }

    /**
     * 按 spuId 批量拼装列表行；查不到 SPU 的 ID 也会返回一行占位数据。
     */
    public Map<Long, Map<String, Object>> bySpuIds(Collection<Long> spuIds) {
        Map<Long, Map<String, Object>> result = new LinkedHashMap<>();
        if (spuIds == null || spuIds.isEmpty()) {
            return result;
        }
        Map<Long, Spu> spus = new HashMap<>();
        for (Spu spu : spuMapper.selectBatchIds(spuIds)) {
            spus.put(spu.getId(), spu);
        }
        Map<Long, BigDecimal> prices = new HashMap<>();
        List<SpuMinPrice> rows = skuMapper.selectMinPrices(spuIds, TenantContext.getTenantId());
        if (rows != null) {
            for (SpuMinPrice row : rows) {
                prices.put(row.getSpuId(), row.getMinPrice());
            }
        }
        for (Long spuId : spuIds) {
            Spu spu = spus.get(spuId);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("spuId", spuId);
            if (spu == null) {
                row.put("name", INVALID_NAME);
                row.put("subTitle", null);
                row.put("mainImage", null);
                row.put("price", null);
                row.put("soldCount", 0);
                row.put("status", 0);
            } else {
                row.put("name", spu.getName());
                row.put("subTitle", spu.getSubTitle());
                row.put("mainImage", spu.getMainImage());
                row.put("price", prices.get(spuId));
                row.put("soldCount", spu.getSoldCount() == null ? 0 : spu.getSoldCount());
                row.put("status", spu.getStatus() == null ? 0 : spu.getStatus());
            }
            row.put("onSale", Integer.valueOf(STATUS_ON_SALE).equals(row.get("status")));
            result.put(spuId, row);
        }
        return result;
    }
}
