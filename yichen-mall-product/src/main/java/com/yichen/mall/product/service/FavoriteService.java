package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Favorite;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.FavoriteMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 商品收藏服务（M24）：加/取消收藏、收藏状态、我的收藏列表。
 *
 * <p>收藏幂等：唯一键 {@code (user_id, spu_id, deleted)} 兜底，重复收藏吞掉唯一键冲突，不报错给前端。
 */
@Service
public class FavoriteService {

    private static final long DEFAULT_PAGE_SIZE = 20L;

    private final FavoriteMapper favoriteMapper;
    private final SpuMapper spuMapper;
    private final MemberProductRows memberProductRows;

    public FavoriteService(FavoriteMapper favoriteMapper, SpuMapper spuMapper,
                           MemberProductRows memberProductRows) {
        this.favoriteMapper = favoriteMapper;
        this.spuMapper = spuMapper;
        this.memberProductRows = memberProductRows;
    }

    /** 加入收藏；已收藏时直接返回当前状态，不报错。 */
    public Map<String, Object> add(Long userId, Long spuId) {
        requireSpuId(spuId);
        requireSpu(spuId);
        Favorite favorite = new Favorite();
        favorite.setUserId(userId);
        favorite.setSpuId(spuId);
        favorite.setCreatedAt(LocalDateTime.now());
        favorite.setTenantId(TenantContext.getTenantId());
        favorite.setDeleted(0);
        try {
            favoriteMapper.insert(favorite);
        } catch (DuplicateKeyException ignore) {
            // 并发重复收藏 / 早已收藏：唯一键兜底，按「已收藏」返回
        }
        return status(userId, spuId);
    }

    /** 取消收藏；本来没收藏也返回成功（前端按返回的 favorited=false 重绘）。 */
    public Map<String, Object> cancel(Long userId, Long spuId) {
        requireSpuId(spuId);
        favoriteMapper.cancel(userId, spuId);
        return status(userId, spuId);
    }

    /** 收藏状态：商品详情页进页时决定按钮是否点亮。 */
    public Map<String, Object> status(Long userId, Long spuId) {
        requireSpuId(spuId);
        long count = favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getSpuId, spuId));
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("spuId", spuId);
        map.put("favorited", count > 0);
        map.put("favoriteCount", favoriteMapper.countByUser(userId));
        return map;
    }

    /** 我的收藏：按收藏时间倒序，价格取该 SPU 最低 SKU 价，下架商品保留并标记 onSale=false。 */
    public PageResult<Map<String, Object>> page(Long userId, long pageNo, long pageSize) {
        Page<Favorite> page = favoriteMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                new LambdaQueryWrapper<Favorite>()
                        .eq(Favorite::getUserId, userId)
                        .orderByDesc(Favorite::getCreatedAt)
                        .orderByDesc(Favorite::getId));
        List<Favorite> records = page.getRecords();
        Map<Long, Map<String, Object>> rows = memberProductRows.bySpuIds(
                records.stream().map(Favorite::getSpuId).distinct().toList());
        List<Map<String, Object>> list = records.stream().map(favorite -> {
            Map<String, Object> row = new LinkedHashMap<>(rows.get(favorite.getSpuId()));
            row.put("favoriteId", favorite.getId());
            row.put("favoritedAt", favorite.getCreatedAt());
            return row;
        }).toList();
        return PageResult.of(page.getTotal(), list);
    }

    private void requireSpu(Long spuId) {
        Spu spu = spuMapper.selectById(spuId);
        if (spu == null) {
            throw new BizException("商品不存在");
        }
    }

    private void requireSpuId(Long spuId) {
        if (spuId == null || spuId <= 0) {
            throw new BizException("商品 ID 不合法");
        }
    }
}
