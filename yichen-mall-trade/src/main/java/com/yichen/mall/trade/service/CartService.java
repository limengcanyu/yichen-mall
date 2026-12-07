package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.dto.CartItemRequest;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 购物车服务：Redis Hash 存储（key=yichen:cart:{userId}，field=skuId，value=数量）。
 */
@Service
public class CartService {

    private static final String KEY_PREFIX = "yichen:cart:";

    private final StringRedisTemplate redisTemplate;
    private final SkuMapper skuMapper;

    public CartService(StringRedisTemplate redisTemplate, SkuMapper skuMapper) {
        this.redisTemplate = redisTemplate;
        this.skuMapper = skuMapper;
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
     * 购物车列表。SKU 已删除/禁用的条目自动清理并跳过。
     */
    public List<Map<String, Object>> list(Long userId) {
        HashOperations<String, String, String> ops = cartOps();
        Map<String, String> entries = ops.entries(key(userId));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            Long skuId = Long.valueOf(entry.getKey());
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                ops.delete(key(userId), entry.getKey());
                continue;
            }
            int quantity = Integer.parseInt(entry.getValue());
            result.add(Map.of(
                    "skuId", skuId,
                    "spuId", sku.getSpuId(),
                    "skuName", sku.getName(),
                    "price", sku.getPrice(),
                    "stock", sku.getStock(),
                    "quantity", quantity,
                    "subtotal", sku.getPrice().multiply(BigDecimal.valueOf(quantity))));
        }
        return result;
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
