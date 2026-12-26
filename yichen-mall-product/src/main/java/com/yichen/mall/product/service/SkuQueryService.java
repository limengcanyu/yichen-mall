package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.SkuOptionView;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 管理端 SKU 选项查询（M62）：给「盘点手工选 SKU」这类需要按关键词挑规格的场景用。
 *
 * <p>关键词同时匹配 SKU 编码、SKU 名称与所属商品名；商品名要先查一层 {@code pms_spu}
 * （SKU 表不冗余商品名），所以用「先取 SPU id 再 OR IN」而不是 join——与
 * {@code SkuStockImportService} 的导出筛选口径一致。
 */
@Service
public class SkuQueryService {

    /** 关键词上限，与其它列表一致。 */
    private static final int MAX_KEYWORD = 32;

    private static final long DEFAULT_PAGE_SIZE = 20;

    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;

    public SkuQueryService(SkuMapper skuMapper, SpuMapper spuMapper) {
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
    }

    /** 分页选项：按商品、ID 升序，保证同一商品下的规格连续。 */
    public PageResult<SkuOptionView> options(String keyword, long pageNo, long pageSize) {
        String kw = trimToNull(keyword);
        LambdaQueryWrapper<Sku> wrapper = new LambdaQueryWrapper<>();
        if (kw != null) {
            if (kw.length() > MAX_KEYWORD) {
                throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
            }
            List<Long> spuIds = spuMapper.selectList(new LambdaQueryWrapper<Spu>()
                            .select(Spu::getId)
                            .like(Spu::getName, kw))
                    .stream().map(Spu::getId).toList();
            wrapper.and(w -> {
                w.like(Sku::getSkuNo, kw).or().like(Sku::getName, kw);
                if (!spuIds.isEmpty()) {
                    w.or().in(Sku::getSpuId, spuIds);
                }
            });
        }
        wrapper.orderByAsc(Sku::getSpuId).orderByAsc(Sku::getId);
        Page<Sku> page = skuMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        Map<Long, String> spuNames = spuNamesOf(page.getRecords());
        List<SkuOptionView> rows = page.getRecords().stream()
                .map(sku -> SkuOptionView.of(sku, spuNames.get(sku.getSpuId())))
                .toList();
        return PageResult.of(page.getTotal(), rows);
    }

    private Map<Long, String> spuNamesOf(List<Sku> skus) {
        List<Long> spuIds = skus.stream().map(Sku::getSpuId)
                .filter(Objects::nonNull).distinct().toList();
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>();
        for (Spu spu : spuMapper.selectBatchIds(spuIds)) {
            names.put(spu.getId(), spu.getName());
        }
        return names;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
