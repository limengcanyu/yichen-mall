package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.FlashSaleRequest;
import com.yichen.mall.product.entity.FlashSale;
import com.yichen.mall.product.entity.FlashSaleItem;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.FlashSaleItemMapper;
import com.yichen.mall.product.mapper.FlashSaleMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 限时折扣服务（M31）：单品促销价的<b>唯一取价入口</b>与活动维护。
 *
 * <p>三条不变量（列表、详情、购物车、试算、下单都只能走这里，禁止另算一套）：
 * <ol>
 *   <li>命中 = 活动 {@code enabled=1} 且 {@code start_time <= now < end_time}，且该明细挂到当前 SKU；</li>
 *   <li>成交价恒 {@code MIN(promo_price, sku.price)}，促销价不低于原价时视为未命中（不出现同价划线）；</li>
 *   <li>促销价不改 SKU 主数据、不改历史订单，订单只快照 {@code origin_price/flash_sale_id/flash_sale_name}。</li>
 * </ol>
 *
 * <p>M48-2：启用活动列表走 {@link FlashSaleCache}（默认 30 秒），<b>时间窗仍在内存按请求时刻判定</b>，
 * 因此活动的到点开始/结束精度不变，缓存的只是「运营的启停与编辑」；写路径主动失效。
 */
@Service
public class FlashSaleService {

    private static final int MAX_NAME_LENGTH = 32;
    private static final int MAX_ITEMS = 50;
    private static final int DEFAULT_SORT_NO = 10;
    private static final int AMOUNT_SCALE = 2;
    private static final BigDecimal MIN_PROMO_PRICE = new BigDecimal("0.01");
    private static final int SPU_ON_SALE = 1;

    public static final String STATE_RUNNING = "running";
    public static final String STATE_UPCOMING = "upcoming";
    public static final String STATE_ENDED = "ended";
    public static final String STATE_DISABLED = "disabled";

    private final FlashSaleMapper flashSaleMapper;
    private final FlashSaleItemMapper itemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final FlashSaleCache flashSaleCache;
    private final Clock clock;

    @Autowired
    public FlashSaleService(FlashSaleMapper flashSaleMapper, FlashSaleItemMapper itemMapper,
                            SkuMapper skuMapper, SpuMapper spuMapper, FlashSaleCache flashSaleCache) {
        this(flashSaleMapper, itemMapper, skuMapper, spuMapper, flashSaleCache, Clock.systemDefaultZone());
    }

    /** 测试可注入时钟：验证「启用集合被缓存后，时间窗仍按请求时刻精确判定」。 */
    FlashSaleService(FlashSaleMapper flashSaleMapper, FlashSaleItemMapper itemMapper,
                     SkuMapper skuMapper, SpuMapper spuMapper, FlashSaleCache flashSaleCache, Clock clock) {
        this.flashSaleMapper = flashSaleMapper;
        this.itemMapper = itemMapper;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.flashSaleCache = flashSaleCache;
        this.clock = clock;
    }

    /**
     * 单个 SKU 的取价结果：{@code saleId} 为空表示未命中，{@code price} 此时等于 {@code originPrice}。
     *
     * <p>命中时 {@code promoPrice} 是活动配置价，{@code price} 是实际成交价（两者可能不同，促销价被原价封顶）。
     */
    public record FlashPrice(Long skuId, Long saleId, String saleName,
                             LocalDateTime startTime, LocalDateTime endTime,
                             BigDecimal originPrice, BigDecimal promoPrice, BigDecimal price) {

        public boolean active() {
            return saleId != null;
        }
    }

    // ---------- 取价（列表 / 详情 / 购物车 / 试算 / 下单共用） ----------

    /**
     * 批量取价：入参是 SKU 原价表，返回同 key 集合的取价结果（未命中的 {@code saleId} 为空）。
     */
    public Map<Long, FlashPrice> pricesOf(Map<Long, BigDecimal> originPrices) {
        if (originPrices == null || originPrices.isEmpty()) {
            return Map.of();
        }
        Map<Long, FlashPrice> result = new LinkedHashMap<>();
        Map<Long, FlashSaleItem> hitItems = hitItemsOf(originPrices.keySet());
        Map<Long, FlashSale> sales = salesOf(hitItems.values().stream().map(FlashSaleItem::getSaleId).toList());
        for (Map.Entry<Long, BigDecimal> entry : originPrices.entrySet()) {
            Long skuId = entry.getKey();
            BigDecimal origin = scale(entry.getValue() == null ? BigDecimal.ZERO : entry.getValue());
            FlashSaleItem item = hitItems.get(skuId);
            FlashSale sale = item == null ? null : sales.get(item.getSaleId());
            if (item == null || sale == null || item.getPromoPrice() == null
                    || item.getPromoPrice().compareTo(origin) >= 0) {
                result.put(skuId, new FlashPrice(skuId, null, null, null, null, origin, null, origin));
                continue;
            }
            result.put(skuId, new FlashPrice(skuId, sale.getId(), sale.getName(),
                    sale.getStartTime(), sale.getEndTime(), origin,
                    scale(item.getPromoPrice()), scale(item.getPromoPrice())));
        }
        return result;
    }

    /** 单个 SKU 取价（详情/加购用）。 */
    public FlashPrice priceOf(Long skuId, BigDecimal originPrice) {
        return pricesOf(Map.of(skuId, originPrice == null ? BigDecimal.ZERO : originPrice)).get(skuId);
    }

    /** 一组 SKU 里是否有进行中的活动（列表角标/首页横条用）。 */
    public boolean anyActive(Collection<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return false;
        }
        return !hitItemsOf(skuIds).isEmpty();
    }

    /** 生效明细：按 {@code sort_no, id} 取每个 SKU 命中价最低的一条（同 SKU 多活动时价格更低者优先）。 */
    private Map<Long, FlashSaleItem> hitItemsOf(Collection<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return Map.of();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Set<Long> activeSaleIds = new HashSet<>();
        enabledSales().stream()
                .filter(sale -> inWindow(sale, now))
                .forEach(sale -> activeSaleIds.add(sale.getId()));
        if (activeSaleIds.isEmpty()) {
            return Map.of();
        }
        List<FlashSaleItem> items = itemMapper.selectList(new LambdaQueryWrapper<FlashSaleItem>()
                .in(FlashSaleItem::getSkuId, skuIds)
                .in(FlashSaleItem::getSaleId, activeSaleIds)
                .orderByAsc(FlashSaleItem::getSortNo)
                .orderByAsc(FlashSaleItem::getId));
        Map<Long, FlashSaleItem> map = new HashMap<>();
        for (FlashSaleItem item : items) {
            FlashSaleItem exist = map.get(item.getSkuId());
            if (exist == null || item.getPromoPrice().compareTo(exist.getPromoPrice()) < 0) {
                map.put(item.getSkuId(), item);
            }
        }
        return map;
    }

    private Map<Long, FlashSale> salesOf(List<Long> saleIds) {
        if (saleIds == null || saleIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = new HashSet<>(saleIds);
        Map<Long, FlashSale> map = new HashMap<>();
        // 命中取价的活动必然在启用集合里：先从缓存取，省掉一次 selectBatchIds
        for (FlashSale sale : enabledSales()) {
            if (ids.contains(sale.getId())) {
                map.put(sale.getId(), sale);
            }
        }
        List<Long> missing = ids.stream().filter(id -> !map.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            // 兜底：缓存刚好被别的线程清空时，不能丢活动的名称与时间窗
            flashSaleMapper.selectBatchIds(missing).forEach(sale -> map.put(sale.getId(), sale));
        }
        return map;
    }

    /** 当前租户的启用活动（M48-2：走 30 秒本地缓存；{@code cache-seconds<=0} 时每次都查库）。 */
    private List<FlashSale> enabledSales() {
        return flashSaleCache.enabled(TenantContext.getTenantId(),
                () -> flashSaleMapper.selectList(enabledQuery()));
    }

    /** 启用活动查询：不带时间窗——时间窗在内存里按请求时刻判定（M48-2）。 */
    private LambdaQueryWrapper<FlashSale> enabledQuery() {
        return new LambdaQueryWrapper<FlashSale>()
                .eq(FlashSale::getEnabled, 1)
                .orderByAsc(FlashSale::getSortNo)
                .orderByAsc(FlashSale::getId);
    }

    /** 时间窗与启停判定：{@code enabled=1} 且 {@code start_time <= now < end_time}。 */
    private boolean inWindow(FlashSale sale, LocalDateTime now) {
        return sale.getEnabled() != null && sale.getEnabled() == 1
                && sale.getStartTime() != null && sale.getEndTime() != null
                && !sale.getStartTime().isAfter(now)
                && sale.getEndTime().isAfter(now);
    }

    // ---------- 买家 ----------

    /** 买家可见：只出进行中的活动，明细带 SKU / SPU 名称与原价，供首页横条与详情倒计时直接用。 */
    public List<Map<String, Object>> mallList() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlashSale> actives = enabledSales().stream().filter(sale -> inWindow(sale, now)).toList();
        if (actives.isEmpty()) {
            return List.of();
        }
        Map<Long, List<FlashSaleItem>> items = itemsOf(actives.stream().map(FlashSale::getId).toList());
        List<Map<String, Object>> result = new ArrayList<>();
        for (FlashSale sale : actives) {
            List<FlashSaleItem> list = items.getOrDefault(sale.getId(), List.of());
            if (list.isEmpty()) {
                continue;
            }
            Map<Long, Sku> skus = skusOf(list.stream().map(FlashSaleItem::getSkuId).toList());
            Map<Long, Spu> spus = spusOf(skus.values().stream().map(Sku::getSpuId).toList());
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", sale.getId());
            map.put("name", sale.getName());
            map.put("startTime", sale.getStartTime());
            map.put("endTime", sale.getEndTime());
            map.put("items", list.stream().map(item -> mallItemView(item, skus.get(item.getSkuId()), spus)).toList());
            result.add(map);
        }
        return result;
    }

    // ---------- 管理端 ----------

    public List<Map<String, Object>> adminList(Integer enabled, String state) {
        LambdaQueryWrapper<FlashSale> wrapper = new LambdaQueryWrapper<FlashSale>()
                .eq(enabled != null, FlashSale::getEnabled, enabled)
                .orderByAsc(FlashSale::getSortNo)
                .orderByDesc(FlashSale::getId);
        List<FlashSale> sales = flashSaleMapper.selectList(wrapper);
        if (sales.isEmpty()) {
            return List.of();
        }
        Map<Long, List<FlashSaleItem>> items = itemsOf(sales.stream().map(FlashSale::getId).toList());
        Map<Long, Sku> skus = skusOf(items.values().stream().flatMap(List::stream)
                .map(FlashSaleItem::getSkuId).toList());
        Map<Long, Spu> spus = spusOf(skus.values().stream().map(Sku::getSpuId).toList());
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> result = new ArrayList<>();
        for (FlashSale sale : sales) {
            String current = stateOf(sale, now);
            if (state != null && !state.isBlank() && !state.equals(current)) {
                continue;
            }
            result.add(adminView(sale, items.getOrDefault(sale.getId(), List.of()), current, skus, spus));
        }
        return result;
    }

    @Transactional
    public Long create(FlashSaleRequest request) {
        validate(request, null);
        FlashSale sale = new FlashSale();
        apply(sale, request);
        flashSaleMapper.insert(sale);
        insertItems(sale.getId(), request.getItems());
        flashSaleCache.invalidate();
        return sale.getId();
    }

    @Transactional
    public void update(Long id, FlashSaleRequest request) {
        FlashSale sale = flashSaleMapper.selectById(id);
        if (sale == null) {
            throw new BizException("活动不存在");
        }
        validate(request, id);
        apply(sale, request);
        flashSaleMapper.updateById(sale);
        // 明细整组覆盖：逻辑删旧明细再插新的，历史订单已落快照不受影响
        itemMapper.delete(new LambdaQueryWrapper<FlashSaleItem>().eq(FlashSaleItem::getSaleId, id));
        insertItems(id, request.getItems());
        flashSaleCache.invalidate();
    }

    @Transactional
    public void updateStatus(Long id, Integer enabled) {
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new BizException("启停状态不合法");
        }
        FlashSale sale = flashSaleMapper.selectById(id);
        if (sale == null) {
            throw new BizException("活动不存在");
        }
        if (enabled == 1) {
            // 开启时要挡住「同一 SKU 两条活动同时生效」，否则价格口径会变成竞态
            assertNoOverlap(skuIdsOf(id), sale.getStartTime(), sale.getEndTime(), id);
        }
        sale.setEnabled(enabled);
        flashSaleMapper.updateById(sale);
        flashSaleCache.invalidate();
    }

    // ---------- 内部 ----------

    private Map<Long, List<FlashSaleItem>> itemsOf(List<Long> saleIds) {
        if (saleIds == null || saleIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<FlashSaleItem>> map = new LinkedHashMap<>();
        itemMapper.selectList(new LambdaQueryWrapper<FlashSaleItem>()
                        .in(FlashSaleItem::getSaleId, saleIds)
                        .orderByAsc(FlashSaleItem::getSortNo)
                        .orderByAsc(FlashSaleItem::getId))
                .forEach(item -> map.computeIfAbsent(item.getSaleId(), k -> new ArrayList<>()).add(item));
        return map;
    }

    private List<Long> skuIdsOf(Long saleId) {
        return itemMapper.selectList(new LambdaQueryWrapper<FlashSaleItem>()
                        .eq(FlashSaleItem::getSaleId, saleId))
                .stream().map(FlashSaleItem::getSkuId).toList();
    }

    private Map<Long, Sku> skusOf(Collection<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Sku> map = new HashMap<>();
        skuMapper.selectBatchIds(new HashSet<>(skuIds)).forEach(sku -> map.put(sku.getId(), sku));
        return map;
    }

    private Map<Long, Spu> spusOf(Collection<Long> spuIds) {
        if (spuIds == null || spuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Spu> map = new HashMap<>();
        spuMapper.selectBatchIds(new HashSet<>(spuIds)).forEach(spu -> map.put(spu.getId(), spu));
        return map;
    }

    private void insertItems(Long saleId, List<FlashSaleRequest.Item> items) {
        int sortNo = 1;
        for (FlashSaleRequest.Item requestItem : items) {
            FlashSaleItem entity = new FlashSaleItem();
            entity.setTenantId(TenantContext.getTenantId());
            entity.setSaleId(saleId);
            entity.setSkuId(requestItem.getSkuId());
            entity.setPromoPrice(scale(requestItem.getPromoPrice()));
            entity.setSortNo(sortNo++);
            itemMapper.insert(entity);
        }
    }

    private void apply(FlashSale sale, FlashSaleRequest request) {
        sale.setName(request.getName().trim());
        sale.setStartTime(request.getStartTime());
        sale.setEndTime(request.getEndTime());
        sale.setEnabled(request.getEnabled() == null ? 1 : request.getEnabled());
        sale.setSortNo(request.getSortNo() == null ? DEFAULT_SORT_NO : request.getSortNo());
    }

    private void validate(FlashSaleRequest request, Long excludeId) {
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            throw new BizException("活动名称需为 1–" + MAX_NAME_LENGTH + " 个字");
        }
        if (request.getStartTime() == null || request.getEndTime() == null) {
            throw new BizException("请填写活动开始与结束时间");
        }
        if (!request.getStartTime().isBefore(request.getEndTime())) {
            throw new BizException("结束时间必须晚于开始时间");
        }
        if (!request.getEndTime().isAfter(LocalDateTime.now())) {
            throw new BizException("结束时间必须晚于当前时间");
        }
        if (request.getEnabled() != null && request.getEnabled() != 0 && request.getEnabled() != 1) {
            throw new BizException("启停状态不合法");
        }
        List<FlashSaleRequest.Item> items = request.getItems();
        if (items == null || items.isEmpty()) {
            throw new BizException("请至少选择一个商品规格");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BizException("一条活动最多 " + MAX_ITEMS + " 个商品规格");
        }
        boolean duplicatedName = flashSaleMapper.selectCount(new LambdaQueryWrapper<FlashSale>()
                .eq(FlashSale::getName, name)
                .ne(excludeId != null, FlashSale::getId, excludeId)) > 0;
        if (duplicatedName) {
            throw new BizException("活动名称已存在");
        }

        Set<Long> seen = new HashSet<>();
        for (FlashSaleRequest.Item item : items) {
            if (item == null || item.getSkuId() == null) {
                throw new BizException("请选择商品规格");
            }
            if (!seen.add(item.getSkuId())) {
                throw new BizException("同一活动的商品规格不能重复");
            }
            Sku sku = skuMapper.selectById(item.getSkuId());
            if (sku == null) {
                throw new BizException("商品规格不存在");
            }
            Spu spu = spuMapper.selectById(sku.getSpuId());
            if (spu == null || spu.getStatus() == null || spu.getStatus() != SPU_ON_SALE) {
                throw new BizException("商品「" + sku.getName() + "」已下架，不能参加限时折扣");
            }
            BigDecimal promo = scale(item.getPromoPrice());
            if (promo == null || promo.compareTo(MIN_PROMO_PRICE) < 0) {
                throw new BizException("促销价至少 " + MIN_PROMO_PRICE.toPlainString() + " 元");
            }
            if (promo.compareTo(sku.getPrice()) >= 0) {
                throw new BizException("「" + sku.getName() + "」的促销价需低于原价 " + plain(sku.getPrice()) + " 元");
            }
        }
        if (request.getEnabled() == null || request.getEnabled() == 1) {
            assertNoOverlap(seen, request.getStartTime(), request.getEndTime(), excludeId);
        }
    }

    /** 同一 SKU 同时只允许一条启用活动：时间窗重叠即拒绝，报文带冲突活动名与时间段。 */
    private void assertNoOverlap(Collection<Long> skuIds, LocalDateTime start, LocalDateTime end, Long excludeId) {
        if (skuIds == null || skuIds.isEmpty()) {
            return;
        }
        List<FlashSale> enabled = flashSaleMapper.selectList(new LambdaQueryWrapper<FlashSale>()
                .eq(FlashSale::getEnabled, 1)
                .ne(excludeId != null, FlashSale::getId, excludeId)
                .lt(FlashSale::getStartTime, end)
                .gt(FlashSale::getEndTime, start));
        if (enabled.isEmpty()) {
            return;
        }
        Map<Long, List<FlashSaleItem>> items = itemsOf(enabled.stream().map(FlashSale::getId).toList());
        for (FlashSale other : enabled) {
            List<FlashSaleItem> list = items.getOrDefault(other.getId(), List.of());
            boolean conflict = list.stream().anyMatch(item -> skuIds.contains(item.getSkuId()));
            if (conflict) {
                throw new BizException("与活动「" + other.getName() + "」（" + windowText(other)
                        + "）的规格时间重叠，同一规格同时只能参加一条限时折扣");
            }
        }
    }

    private String windowText(FlashSale sale) {
        return sale.getStartTime() + " ~ " + sale.getEndTime();
    }

    private Map<String, Object> mallItemView(FlashSaleItem item, Sku sku, Map<Long, Spu> spus) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("skuId", item.getSkuId());
        map.put("skuName", sku == null ? null : sku.getName());
        map.put("spuId", sku == null ? null : sku.getSpuId());
        Spu spu = sku == null ? null : spus.get(sku.getSpuId());
        map.put("spuName", spu == null ? null : spu.getName());
        map.put("originPrice", sku == null ? null : scale(sku.getPrice()));
        map.put("promoPrice", scale(item.getPromoPrice()));
        return map;
    }

    private Map<String, Object> adminView(FlashSale sale, List<FlashSaleItem> items, String state,
                                         Map<Long, Sku> skus, Map<Long, Spu> spus) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", sale.getId());
        map.put("name", sale.getName());
        map.put("startTime", sale.getStartTime());
        map.put("endTime", sale.getEndTime());
        map.put("enabled", sale.getEnabled());
        map.put("sortNo", sale.getSortNo());
        map.put("state", state);
        map.put("stateText", stateText(state));
        map.put("itemCount", items.size());
        map.put("items", items.stream().map(item -> adminItemView(item, skus.get(item.getSkuId()), spus)).toList());
        map.put("createdAt", sale.getCreatedAt());
        return map;
    }

    private Map<String, Object> adminItemView(FlashSaleItem item, Sku sku, Map<Long, Spu> spus) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("skuId", item.getSkuId());
        map.put("skuName", sku == null ? null : sku.getName());
        map.put("spuId", sku == null ? null : sku.getSpuId());
        Spu spu = sku == null ? null : spus.get(sku.getSpuId());
        map.put("spuName", spu == null ? null : spu.getName());
        map.put("price", sku == null ? null : scale(sku.getPrice()));
        map.put("promoPrice", scale(item.getPromoPrice()));
        if (sku != null && item.getPromoPrice() != null) {
            map.put("discount", scale(sku.getPrice().subtract(item.getPromoPrice())));
        }
        return map;
    }

    private String stateOf(FlashSale sale, LocalDateTime now) {
        if (sale.getEnabled() == null || sale.getEnabled() != 1) {
            return STATE_DISABLED;
        }
        if (now.isBefore(sale.getStartTime())) {
            return STATE_UPCOMING;
        }
        if (!now.isBefore(sale.getEndTime())) {
            return STATE_ENDED;
        }
        return STATE_RUNNING;
    }

    private String stateText(String state) {
        return switch (state) {
            case STATE_RUNNING -> "进行中";
            case STATE_UPCOMING -> "未开始";
            case STATE_ENDED -> "已结束";
            default -> "已停用";
        };
    }

    private BigDecimal scale(BigDecimal value) {
        return value == null ? null : value.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    private String plain(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        return value.stripTrailingZeros().toPlainString();
    }
}
