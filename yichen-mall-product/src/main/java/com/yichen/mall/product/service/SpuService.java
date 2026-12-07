package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 商品 SPU/SKU 服务。
 */
@Service
public class SpuService {

    private static final long DEFAULT_TENANT_ID = 0L;

    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;

    public SpuService(SpuMapper spuMapper, SkuMapper skuMapper) {
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
    }

    @Transactional
    public Long create(SpuCreateRequest request) {
        Spu spu = new Spu();
        spu.setName(request.getName());
        spu.setCategoryId(request.getCategoryId());
        spu.setSubTitle(request.getSubTitle());
        spu.setMainImage(request.getMainImage());
        spu.setStatus(0);
        spu.setTenantId(DEFAULT_TENANT_ID);
        spuMapper.insert(spu);

        for (SpuCreateRequest.SkuItem item : request.getSkus()) {
            Sku sku = new Sku();
            sku.setSpuId(spu.getId());
            sku.setName(item.getName());
            sku.setPrice(item.getPrice());
            sku.setStock(item.getStock());
            sku.setStatus(1);
            sku.setTenantId(DEFAULT_TENANT_ID);
            skuMapper.insert(sku);
        }
        return spu.getId();
    }

    public PageResult<Map<String, Object>> page(long pageNo, long pageSize, Long categoryId, String name) {
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<Spu>()
                .eq(categoryId != null, Spu::getCategoryId, categoryId)
                .like(name != null && !name.isBlank(), Spu::getName, name)
                .orderByDesc(Spu::getId);
        Page<Spu> page = spuMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        List<Map<String, Object>> records = page.getRecords().stream().map(this::toMap).toList();
        return PageResult.of(page.getTotal(), records);
    }

    public Map<String, Object> detail(Long id) {
        Spu spu = spuMapper.selectById(id);
        if (spu == null) {
            throw new BizException("商品不存在");
        }
        Map<String, Object> result = toMap(spu);
        List<Map<String, Object>> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                        .eq(Sku::getSpuId, id)).stream()
                .map(this::skuToMap)
                .toList();
        result.put("skus", skus);
        return result;
    }

    public void updateStatus(Long id, int status) {
        Spu spu = spuMapper.selectById(id);
        if (spu == null) {
            throw new BizException("商品不存在");
        }
        if (status != 0 && status != 1) {
            throw new BizException("非法状态值");
        }
        spu.setStatus(status);
        spuMapper.updateById(spu);
    }

    private Map<String, Object> toMap(Spu spu) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", spu.getId());
        map.put("categoryId", spu.getCategoryId());
        map.put("name", spu.getName());
        map.put("subTitle", spu.getSubTitle());
        map.put("mainImage", spu.getMainImage());
        map.put("status", spu.getStatus());
        return map;
    }

    private Map<String, Object> skuToMap(Sku sku) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", sku.getId());
        map.put("name", sku.getName());
        map.put("price", sku.getPrice());
        map.put("stock", sku.getStock());
        return map;
    }
}
