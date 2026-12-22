package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Footprint;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.FootprintMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 商品浏览足迹服务（M24）：进商品详情页上报、我的足迹列表、清空。
 *
 * <p>存储口径：每人每个 SPU 只留一条，重复浏览刷新时间并累加次数；总量按 {@link #MAX_FOOTPRINTS}
 * 在写入时裁剪，不引入定时任务。下架/删除商品也照常记录，列表里置灰。
 */
@Service
public class FootprintService {

    /** 每人保留的足迹上限，超出在写入时裁掉最旧的。 */
    public static final int MAX_FOOTPRINTS = 200;

    private static final long DEFAULT_PAGE_SIZE = 20L;
    private static final int STATUS_ON_SALE = 1;

    private final FootprintMapper footprintMapper;
    private final SpuMapper spuMapper;
    private final MemberProductRows memberProductRows;

    public FootprintService(FootprintMapper footprintMapper, SpuMapper spuMapper,
                            MemberProductRows memberProductRows) {
        this.footprintMapper = footprintMapper;
        this.spuMapper = spuMapper;
        this.memberProductRows = memberProductRows;
    }

    /**
     * 记录一次浏览。只记上架商品：已下架/已删除返回 {@code recorded=false}，不落库也不报错
     * （前端是 fire-and-forget，不能因为页面里翻到老链接就弹错）。
     */
    public Map<String, Object> record(Long userId, Long spuId) {
        if (spuId == null || spuId <= 0) {
            throw new BizException("商品 ID 不合法");
        }
        Spu spu = spuMapper.selectById(spuId);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("spuId", spuId);
        if (spu == null || !Integer.valueOf(STATUS_ON_SALE).equals(spu.getStatus())) {
            map.put("recorded", false);
            return map;
        }
        footprintMapper.upsert(userId, spuId, TenantContext.getTenantId());
        footprintMapper.trim(userId, MAX_FOOTPRINTS);
        map.put("recorded", true);
        return map;
    }

    /** 我的足迹：按最近浏览时间倒序，价格取该 SPU 最低 SKU 价。 */
    public PageResult<Map<String, Object>> page(Long userId, long pageNo, long pageSize) {
        Page<Footprint> page = footprintMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                new LambdaQueryWrapper<Footprint>()
                        .eq(Footprint::getUserId, userId)
                        .orderByDesc(Footprint::getViewedAt)
                        .orderByDesc(Footprint::getId));
        List<Footprint> records = page.getRecords();
        Map<Long, Map<String, Object>> rows = memberProductRows.bySpuIds(
                records.stream().map(Footprint::getSpuId).distinct().toList());
        List<Map<String, Object>> list = records.stream().map(footprint -> {
            Map<String, Object> row = new LinkedHashMap<>(rows.get(footprint.getSpuId()));
            row.put("footprintId", footprint.getId());
            row.put("viewedAt", footprint.getViewedAt());
            row.put("viewCount", footprint.getViewCount());
            return row;
        }).toList();
        return PageResult.of(page.getTotal(), list);
    }

    /** 清空全部足迹，返回清掉的条数。 */
    public Map<String, Object> clear(Long userId) {
        int cleared = footprintMapper.clear(userId);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("cleared", cleared);
        return map;
    }
}
