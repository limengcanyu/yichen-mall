package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.dto.CartItemRequest;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 购物车服务：Redis Hash 存储（key=yichen:cart:{userId}，field=skuId，value=数量）。
 */
@Service
public class CartService {

    private static final String KEY_PREFIX = "yichen:cart:";

    private final StringRedisTemplate redisTemplate;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;

    public CartService(StringRedisTemplate redisTemplate, SkuMapper skuMapper, SpuMapper spuMapper) {
        this.redisTemplate = redisTemplate;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
    }

    public void add(Long userId, CartItemRequest request) {
        Sku sku = skuMapper.selectById(request.getSkuId());
        if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
            throw new BizException("商品不存在或已下架");
        }
        cartOps().increment(key(userId), String.valueOf(request.getSkuId()), request.getQuantity());
    }

    public void updateQuantity(Long userId, Long skuId, Integer quantity) {
        cartOps().put(key(userId), String.valueOf(skuId), String.valueOf(quantity));
    }

    public void remove(Long userId, Long skuId) {
        cartOps().delete(key(userId), String.valueOf(skuId));
    }

    public void clear(Long userId) {
        redisTemplate.delete(key(userId));
    }

    /**
     * 把 {@code fromUserId} 的购物车并入 {@code toUserId}（数量累加），并清空来源购物车。
     *
     * <p>用于游客注册/登录后回收其购物车。仅允许从游客（负数 userId）迁出，
     * 避免越权读取其他会员的购物车。
     *
     * @return 迁移的条目数
     */
    public int merge(Long fromUserId, Long toUserId) {
        if (fromUserId == null || toUserId == null || fromUserId.equals(toUserId) || fromUserId >= 0) {
            return 0;
        }
        Map<String, String> entries = cartOps().entries(key(fromUserId));
        if (entries.isEmpty()) {
            return 0;
        }
        entries.forEach((skuId, quantity) -> {
            try {
                cartOps().increment(key(toUserId), skuId, Long.parseLong(quantity));
            } catch (NumberFormatException ignored) {
                // 脏数据直接丢弃，不阻塞迁移
            }
        });
        redisTemplate.delete(key(fromUserId));
        return entries.size();
    }

    /**
     * 购物车列表。SKU 已删除/禁用的条目自动清理并跳过。
     */
    public List<Map<String, Object>> list(Long userId) {
        HashOperations<String, String, String> ops = cartOps();
        Map<String, String> entries = ops.entries(key(userId));
        List<Sku> skus = new ArrayList<>();
        for (String skuIdStr : entries.keySet()) {
            Sku sku = skuMapper.selectById(Long.valueOf(skuIdStr));
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                ops.delete(key(userId), skuIdStr);
                continue;
            }
            skus.add(sku);
        }
        Map<Long, Spu> spuMap = loadSpus(skus);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Sku sku : skus) {
            int quantity = Integer.parseInt(entries.get(String.valueOf(sku.getId())));
            Spu spu = spuMap.get(sku.getSpuId());
            Map<String, Object> line = new java.util.HashMap<>();
            line.put("skuId", sku.getId());
            line.put("spuId", sku.getSpuId());
            line.put("skuName", sku.getName());
            line.put("spuName", spu == null ? null : spu.getName());
            line.put("mainImage", spu == null ? null : spu.getMainImage());
            line.put("price", sku.getPrice());
            line.put("stock", sku.getStock());
            line.put("quantity", quantity);
            line.put("subtotal", sku.getPrice().multiply(BigDecimal.valueOf(quantity)));
            result.add(line);
        }
        return result;
    }

    private Map<Long, Spu> loadSpus(List<Sku> skus) {
        List<Long> spuIds = skus.stream().map(Sku::getSpuId).distinct().toList();
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        return spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 结算时取购物车数量，不存在则报错。
     */
    public Integer getQuantity(Long userId, Long skuId) {
        Object value = cartOps().get(key(userId), String.valueOf(skuId));
        if (value == null) {
            throw new BizException("购物车中不存在该商品：" + skuId);
        }
        return Integer.parseInt(String.valueOf(value));
    }

    public void removeItems(Long userId, List<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return;
        }
        Object[] fields = skuIds.stream().map(String::valueOf).toArray();
        cartOps().delete(key(userId), fields);
    }

    private HashOperations<String, String, String> cartOps() {
        return redisTemplate.opsForHash();
    }

    private String key(Long userId) {
        return KEY_PREFIX + userId;
    }
}
