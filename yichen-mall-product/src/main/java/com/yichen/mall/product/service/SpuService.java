package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.CategoryMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 商品 SPU/SKU 服务。
 */
@Service
public class SpuService {

    private static final long DEFAULT_TENANT_ID = 0L;
    private static final long DEFAULT_ADMIN_PAGE_SIZE = 10L;
    private static final long DEFAULT_MALL_PAGE_SIZE = 20L;

    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;
    private final CategoryMapper categoryMapper;

    public SpuService(SpuMapper spuMapper, SkuMapper skuMapper, CategoryMapper categoryMapper) {
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
        this.categoryMapper = categoryMapper;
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
        Page<Spu> page = spuMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_ADMIN_PAGE_SIZE)),
                wrapper);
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

    /**
     * 买家前台商品分页：仅上架商品，附带最低 SKU 价（用于列表卡片展示）。
     *
     * <p>按分类筛选时自动包含其所有子分类商品——买家点「数码电子」应看到
     * 手机/平板等子分类下的全部商品，而不是空列表。
     */
    public PageResult<Map<String, Object>> mallPage(long pageNo, long pageSize, Long categoryId, String keyword) {
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<Spu>()
                .eq(Spu::getStatus, 1)
                .like(keyword != null && !keyword.isBlank(), Spu::getName, keyword)
                .orderByDesc(Spu::getId);
        if (categoryId != null) {
            wrapper.in(Spu::getCategoryId, categoryAndDescendantIds(categoryId));
        }
        Page<Spu> page = spuMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_MALL_PAGE_SIZE)),
                wrapper);
        List<Spu> spus = page.getRecords();
        Map<Long, BigDecimal> minPrices = minPriceBySpuIds(spus.stream().map(Spu::getId).toList());
        List<Map<String, Object>> records = spus.stream().map(spu -> {
            Map<String, Object> map = toMap(spu);
            map.put("price", minPrices.getOrDefault(spu.getId(), BigDecimal.ZERO));
            return map;
        }).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 分类自身 + 全部后代分类 ID（广度优先，防御异常数据造成环）。 */
    private List<Long> categoryAndDescendantIds(Long rootId) {
        List<Category> all = categoryMapper.selectList(null);
        Map<Long, List<Long>> childrenOf = new HashMap<>();
        for (Category c : all) {
            childrenOf.computeIfAbsent(c.getParentId(), k -> new ArrayList<>()).add(c.getId());
        }
        List<Long> result = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        queue.push(rootId);
        while (!queue.isEmpty()) {
            Long id = queue.poll();
            if (!visited.add(id)) {
                continue;
            }
            result.add(id);
            childrenOf.getOrDefault(id, List.of()).forEach(queue::push);
        }
        return result;
    }

    /**
     * 买家前台商品详情：仅上架商品，附带 SKU 列表。
     */
    public Map<String, Object> mallDetail(Long id) {
        Spu spu = spuMapper.selectById(id);
        if (spu == null || spu.getStatus() == null || spu.getStatus() != 1) {
            throw new BizException("商品不存在或已下架");
        }
        Map<String, Object> result = toMap(spu);
        List<Map<String, Object>> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                        .eq(Sku::getSpuId, id)
                        .eq(Sku::getStatus, 1)
                        .orderByAsc(Sku::getPrice)).stream()
                .map(this::skuToMap)
                .toList();
        result.put("skus", skus);
        result.put("price", skus.isEmpty() ? BigDecimal.ZERO : skus.get(0).get("price"));
        return result;
    }

    private Map<Long, BigDecimal> minPriceBySpuIds(List<Long> spuIds) {
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                .in(Sku::getSpuId, spuIds)
                .eq(Sku::getStatus, 1));
        Map<Long, BigDecimal> result = new HashMap<>();
        for (Sku sku : skus) {
            result.merge(sku.getSpuId(), sku.getPrice(), (a, b) -> a.compareTo(b) <= 0 ? a : b);
        }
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
        // 评价聚合：列表卡片与详情页都直接用，避免前端再发一次请求
        map.put("score", spu.getScore() == null ? BigDecimal.ZERO : spu.getScore());
        map.put("commentCount", spu.getCommentCount() == null ? 0 : spu.getCommentCount());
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
