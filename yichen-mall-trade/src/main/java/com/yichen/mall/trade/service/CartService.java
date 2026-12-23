package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.product.service.FlashSaleService;
import com.yichen.mall.trade.dto.CartItemRequest;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 购物车服务：Redis Hash 存储（key=yichen:cart:{tenantId}:{userId}，field=skuId，value=数量）。
 *
 * <p>每个购物车带 30 天滑动过期：任何写入/查看都会续期，长期不活跃的购物车
 * 由 Redis 自动回收，避免游客数据永久占用内存。
 *
 * <p>key 带租户（M40）：游客 userId 由 clientId 哈希得到、与店铺无关，同一浏览器切店时
 * 若共用一把 key 会把两家店的 SKU 混在一起（切换后另一店的规格被当失效项清掉）。
 * 平台自营的老购物车（无租户段）在同租户下做一次性迁移，迁移后老 key 删除。
 */
@Service
public class CartService {

    private static final String KEY_PREFIX = "yichen:cart:";
    /** M40 之前的 key：yichen:cart:{userId}，只用于平台自营的一次性迁移。 */
    private static final String LEGACY_KEY_PREFIX = "yichen:cart:";
    private static final Duration CART_TTL = Duration.ofDays(30);

    private final StringRedisTemplate redisTemplate;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final FlashSaleService flashSaleService;

    public CartService(StringRedisTemplate redisTemplate, SkuMapper skuMapper, SpuMapper spuMapper,
                       FlashSaleService flashSaleService) {
        this.redisTemplate = redisTemplate;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.flashSaleService = flashSaleService;
    }

    public void add(Long userId, CartItemRequest request) {
        migrateLegacyCart(userId);
        Sku sku = skuMapper.selectById(request.getSkuId());
        if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
            throw new BizException("商品不存在或已下架");
        }
        cartOps().increment(key(userId), String.valueOf(request.getSkuId()), request.getQuantity());
        touch(userId);
    }

    public void updateQuantity(Long userId, Long skuId, Integer quantity) {
        migrateLegacyCart(userId);
        cartOps().put(key(userId), String.valueOf(skuId), String.valueOf(quantity));
        touch(userId);
    }

    public void remove(Long userId, Long skuId) {
        cartOps().delete(key(userId), String.valueOf(skuId));
        touch(userId);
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
        migrateLegacyCart(fromUserId);
        migrateLegacyCart(toUserId);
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
        touch(toUserId);
        redisTemplate.delete(key(fromUserId));
        return entries.size();
    }

    /**
     * 购物车列表。已下架/已删除的 SKU 不静默丢弃，标记为失效行返回，由买家自己清理。
     */
    public List<Map<String, Object>> list(Long userId) {
        migrateLegacyCart(userId);
        HashOperations<String, String, String> ops = cartOps();
        Map<String, String> entries = ops.entries(key(userId));
        if (entries.isEmpty()) {
            return List.of();
        }
        touch(userId); // 查看也续期：活跃用户购物车不会在结算前过期
        List<Long> skuIds = entries.keySet().stream().map(Long::valueOf).toList();
        Map<Long, Sku> skuMap = skuIds.isEmpty() ? Map.of()
                : skuMapper.selectBatchIds(skuIds).stream()
                .collect(Collectors.toMap(Sku::getId, Function.identity(), (a, b) -> a));
        Map<Long, Spu> spuMap = loadSpus(new ArrayList<>(skuMap.values()));
        Map<Long, BigDecimal> originPrices = new java.util.HashMap<>();
        skuMap.values().forEach(sku -> originPrices.put(sku.getId(), sku.getPrice()));
        Map<Long, FlashSaleService.FlashPrice> flashPrices = flashSaleService.pricesOf(originPrices);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Long skuId : skuIds) {
            Sku sku = skuMap.get(skuId);
            int quantity = Integer.parseInt(entries.get(String.valueOf(skuId)));
            Map<String, Object> line = new java.util.HashMap<>();
            line.put("skuId", skuId);
            line.put("quantity", quantity);
            if (sku == null) {
                line.put("spuId", null);
                line.put("skuName", null);
                line.put("spuName", null);
                line.put("mainImage", null);
                line.put("price", BigDecimal.ZERO);
                line.put("stock", 0);
                line.put("subtotal", BigDecimal.ZERO);
                line.put("invalid", true);
                line.put("invalidReason", "商品已不存在");
                result.add(line);
                continue;
            }
            Spu spu = spuMap.get(sku.getSpuId());
            line.put("spuId", sku.getSpuId());
            line.put("skuName", sku.getName());
            line.put("spuName", spu == null ? null : spu.getName());
            line.put("mainImage", spu == null ? null : spu.getMainImage());
            FlashSaleService.FlashPrice flash = flashPrices.get(skuId);
            BigDecimal price = flash == null ? sku.getPrice() : flash.price();
            line.put("originPrice", sku.getPrice());
            line.put("price", price);
            line.put("stock", sku.getStock());
            line.put("subtotal", price.multiply(BigDecimal.valueOf(quantity)));
            if (flash != null && flash.active()) {
                line.put("flashSaleId", flash.saleId());
                line.put("flashSaleName", flash.saleName());
                line.put("flashSaleEndTime", flash.endTime());
            }
            boolean offline = sku.getStatus() == null || sku.getStatus() != 1;
            line.put("invalid", offline);
            if (offline) {
                line.put("invalidReason", "商品已下架");
            }
            result.add(line);
        }
        return result;
    }

    /**
     * 清理失效商品：只删已下架/已删除的 SKU，有效商品不动。返回清理条数。
     */
    public int clearInvalid(Long userId) {
        migrateLegacyCart(userId);
        HashOperations<String, String, String> ops = cartOps();
        Map<String, String> entries = ops.entries(key(userId));
        if (entries.isEmpty()) {
            return 0;
        }
        List<String> invalidFields = new ArrayList<>();
        for (String skuIdStr : entries.keySet()) {
            Sku sku = skuMapper.selectById(Long.valueOf(skuIdStr));
            if (sku == null || sku.getStatus() == null || sku.getStatus() != 1) {
                invalidFields.add(skuIdStr);
            }
        }
        if (invalidFields.isEmpty()) {
            return 0;
        }
        ops.delete(key(userId), invalidFields.toArray());
        touch(userId);
        return invalidFields.size();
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
        migrateLegacyCart(userId);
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
        touch(userId);
    }

    /** 刷新购物车过期时间（30 天滑动窗口）。 */
    private void touch(Long userId) {
        redisTemplate.expire(key(userId), CART_TTL);
    }

    private HashOperations<String, String, String> cartOps() {
        return redisTemplate.opsForHash();
    }

    private String key(Long userId) {
        return KEY_PREFIX + TenantContext.getTenantId() + ':' + userId;
    }

    /**
     * 平台自营的老购物车一次性迁到带租户段的新 key。
     *
     * <p>只在 {@code tenantId = 0} 时执行：其它店铺的老 key 不属于它，回读等于串店。
     * 优先 {@code RENAMENX}（原子、保留 TTL）；新 key 已存在时逐条合并再删老 key，
     * 保证「先加购后进购物车页」也不会丢掉迁移前的条目。
     */
    private void migrateLegacyCart(Long userId) {
        if (TenantContext.getTenantId() != TenantContext.DEFAULT_TENANT_ID) {
            return;
        }
        String legacy = LEGACY_KEY_PREFIX + userId;
        if (!Boolean.TRUE.equals(redisTemplate.hasKey(legacy))) {
            return;
        }
        if (Boolean.TRUE.equals(redisTemplate.renameIfAbsent(legacy, key(userId)))) {
            return;
        }
        Map<String, String> entries = cartOps().entries(legacy);
        if (entries.isEmpty()) {
            redisTemplate.delete(legacy);
            return;
        }
        entries.forEach((skuId, quantity) -> {
            try {
                cartOps().increment(key(userId), skuId, Long.parseLong(quantity));
            } catch (NumberFormatException ignored) {
                // 脏数据直接丢弃，与 merge 一致
            }
        });
        redisTemplate.delete(legacy);
    }
}
