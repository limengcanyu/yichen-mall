package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.product.dto.SpuCreateRequest;
import com.yichen.mall.product.dto.SpuUpdateRequest;
import com.yichen.mall.product.entity.Category;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.entity.Supplier;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 商品 SPU/SKU 服务。
 */
@Service
public class SpuService {

    private static final long DEFAULT_ADMIN_PAGE_SIZE = 10L;
    private static final long DEFAULT_MALL_PAGE_SIZE = 20L;
    private static final int MAX_KEYWORD_LENGTH = 32;
    /**
     * 单个 SKU 的成交价表达式（M31）：{@code MIN(生效促销价, SKU 原价)}，促销价不低于原价时自然回落到原价。
     *
     * <p>只认「启用 + 时间窗内」的活动，与 {@code FlashSaleService} 的取价口径一致；这是 SQL 侧的同一口径副本，
     * 用于价格筛选、价格排序与收藏/足迹列表（Java 侧取价一律走 {@code FlashSaleService}）。
     */
    /**
     * 单个 SKU 的成交价表达式，**不写租户条件**：`TenantLineInnerInterceptor` 会给语句里的每张表
     * （含相关子查询与 JOIN，M43 用 general log 实测确认）追加 {@code tenant_id = ?}。
     *
     * <p>M39~M42 这里曾手拼 {@code tenant_id}，理由是「子查询不在插件改写范围内」——实测是误判，
     * 手拼只会让同一条件出现两次（`i.tenant_id = 0 AND i.tenant_id = 0`），并让隔离契约失去单一来源。
     */
    private static String effectiveSkuPriceSql() {
        return "LEAST(s.price, COALESCE((SELECT MIN(i.promo_price) FROM mkt_flash_sale_item i"
                + " JOIN mkt_flash_sale f ON f.id = i.sale_id"
                + " WHERE i.sku_id = s.id AND i.deleted = 0 AND f.deleted = 0 AND f.enabled = 1"
                + " AND f.start_time <= NOW() AND f.end_time > NOW()"
                + "), s.price))";
    }

    /** 每个 SPU 的最低<b>成交价</b>：价格筛选与价格排序共用同一口径，保证与列表展示价一致。 */
    private static String minPriceSqlExpression() {
        return "(SELECT MIN(" + effectiveSkuPriceSql() + ") FROM pms_sku s WHERE s.spu_id = pms_spu.id"
                + " AND s.deleted = 0)";
    }

    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;
    private final CategoryMapper categoryMapper;
    private final SkuReferenceChecker skuReferenceChecker;
    private final FlashSaleService flashSaleService;
    private final SpuNoService spuNoService;
    private final CatalogCountCache catalogCountCache;
    private final SpuImageService spuImageService;
    private final SupplierService supplierService;

    public SpuService(SpuMapper spuMapper, SkuMapper skuMapper, CategoryMapper categoryMapper,
                      SkuReferenceChecker skuReferenceChecker, FlashSaleService flashSaleService,
                      SpuNoService spuNoService, CatalogCountCache catalogCountCache,
                      SpuImageService spuImageService, SupplierService supplierService) {
        this.spuMapper = spuMapper;
        this.skuMapper = skuMapper;
        this.categoryMapper = categoryMapper;
        this.skuReferenceChecker = skuReferenceChecker;
        this.flashSaleService = flashSaleService;
        this.spuNoService = spuNoService;
        this.catalogCountCache = catalogCountCache;
        this.spuImageService = spuImageService;
        this.supplierService = supplierService;
    }

    /**
     * 新建商品（SPU + SKU）。
     *
     * <p>编码（M44）：{@code spuNo}/{@code skuNo} 可手填，不填则插入后按 id 自动生成并回写；
     * 手填需通过格式、保留号段与同店唯一校验，规格编码必须以商品编码为前缀。
     */
    @Transactional
    public Long create(SpuCreateRequest request) {
        Spu spu = new Spu();
        String customSpuNo = spuNoService.normalizeSpuNo(request.getSpuNo());
        spuNoService.assertSpuNoAvailable(customSpuNo, null);
        spu.setSpuNo(customSpuNo);
        spu.setName(request.getName());
        spu.setCategoryId(request.getCategoryId());
        spu.setSubTitle(request.getSubTitle());
        spu.setMainImage(request.getMainImage());
        spu.setStatus(0);
        spu.setTenantId(TenantContext.getTenantId());
        spuMapper.insert(spu);
        String spuNo = spuNoService.ensureSpuNo(spu);

        for (SpuCreateRequest.SkuItem item : request.getSkus()) {
            Sku sku = new Sku();
            String customSkuNo = spuNoService.normalizeSkuNo(item.getSkuNo(), spuNo);
            spuNoService.assertSkuNoAvailable(customSkuNo, null);
            sku.setSkuNo(customSkuNo);
            sku.setSpuId(spu.getId());
            sku.setName(item.getName());
            sku.setPrice(item.getPrice());
            sku.setStock(item.getStock());
            sku.setStatus(1);
            // 主供应商（M57）：0 与 null 同义（未指定），正数必须是存在的供应商
            sku.setSupplierId(supplierService.normalizeSkuSupplier(normalizeSupplierId(item.getSupplierId())));
            // 采购成本价（M61）：校验与归一只有 SkuCostService 一份，空即未维护
            sku.setCostPrice(SkuCostService.normalize(item.getCostPrice()));
            sku.setTenantId(TenantContext.getTenantId());
            skuMapper.insert(sku);
            spuNoService.ensureSkuNo(sku, spuNo);
        }
        // 相册与详情图（M49）：传 null 不动、空数组即清空，由 replace 内部判定
        spuImageService.replace(spu.getId(), SpuImageService.TYPE_ALBUM, request.getImages());
        spuImageService.replace(spu.getId(), SpuImageService.TYPE_DETAIL, request.getDetailImages());
        return spu.getId();
    }

    /**
     * 编辑商品：SPU 字段直改，SKU 按 id 做 diff（缺失即删除）。
     *
     * <p>已有 SKU 的库存不在此接口修改——编辑表单里的库存是打开页面那一刻的快照，
     * 整行覆盖会抹掉期间下单与取消回补。删除受订单引用保护，有订单的 SKU 只能停用。
     */
    @Transactional
    public void update(Long id, SpuUpdateRequest request) {
        Spu spu = spuMapper.selectById(id);
        if (spu == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "商品不存在");
        }
        List<Sku> existing = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                .eq(Sku::getSpuId, id));
        Map<Long, Sku> existingById = new HashMap<>();
        for (Sku sku : existing) {
            existingById.put(sku.getId(), sku);
        }
        String spuNo = spuNoService.ensureSpuNo(spu);
        Set<Long> seenIds = new HashSet<>();
        for (SpuUpdateRequest.SkuItem item : request.getSkus()) {
            if (item.getId() == null) {
                Sku created = newSku(id, item);
                String customSkuNo = spuNoService.normalizeSkuNo(item.getSkuNo(), spuNo);
                spuNoService.assertSkuNoAvailable(customSkuNo, null);
                created.setSkuNo(customSkuNo);
                skuMapper.insert(created);
                spuNoService.ensureSkuNo(created, spuNo);
                continue;
            }
            Sku target = existingById.get(item.getId());
            if (target == null) {
                throw new BizException(ResultCode.PARAM_ERROR.getCode(), "SKU 不属于该商品");
            }
            if (!seenIds.add(item.getId())) {
                throw new BizException(ResultCode.PARAM_ERROR.getCode(), "SKU 重复提交");
            }
            target.setName(item.getName().trim());
            target.setPrice(item.getPrice());
            if (item.getStatus() != null) {
                target.setStatus(item.getStatus());
            }
            skuMapper.updateById(target);
            // 供应商（M57）：null 不动、0 清空、正数设置——清空必须走 set()，
            // updateById 会跳过 null 写不进去
            if (item.getSupplierId() != null) {
                Long supplierId = normalizeSupplierId(item.getSupplierId());
                skuMapper.update(null, new LambdaUpdateWrapper<Sku>()
                        .eq(Sku::getId, target.getId())
                        .set(Sku::getSupplierId, supplierService.normalizeSkuSupplier(supplierId)));
            }
            // 采购成本价（M61）：同三态——null 不动、0 清空（写 NULL）、正数设置
            if (item.getCostPrice() != null) {
                skuMapper.update(null, new LambdaUpdateWrapper<Sku>()
                        .eq(Sku::getId, target.getId())
                        .set(Sku::getCostPrice, SkuCostService.normalize(item.getCostPrice())));
            }
        }
        for (Sku old : existing) {
            if (seenIds.contains(old.getId())) {
                continue;
            }
            if (skuReferenceChecker.isReferencedByOrder(old.getId())) {
                throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                        "SKU【" + old.getName() + "】已有订单，不能删除，请改为停用");
            }
            skuMapper.deleteById(old.getId());
        }
        spu.setName(request.getName().trim());
        spu.setCategoryId(request.getCategoryId());
        spu.setSubTitle(request.getSubTitle());
        spu.setMainImage(request.getMainImage());
        spuMapper.updateById(spu);
        // 相册与详情图（M49）：整组覆盖，**没带字段 ≠ 清空**——只有显式传数组才动
        spuImageService.replace(id, SpuImageService.TYPE_ALBUM, request.getImages());
        spuImageService.replace(id, SpuImageService.TYPE_DETAIL, request.getDetailImages());
    }

    /** 供应商 ID 归一：null 与 0 都表示「未指定供应商」，其余原样（存在性由 SupplierService 校验）。 */
    private static Long normalizeSupplierId(Long supplierId) {
        return supplierId == null || supplierId == 0L ? null : supplierId;
    }

    private Sku newSku(Long spuId, SpuUpdateRequest.SkuItem item) {
        Sku sku = new Sku();
        sku.setSpuId(spuId);
        sku.setName(item.getName().trim());
        sku.setPrice(item.getPrice());
        sku.setStock(item.getStock() == null ? 0 : item.getStock());
        sku.setStatus(item.getStatus() == null ? 1 : item.getStatus());
        sku.setSupplierId(supplierService.normalizeSkuSupplier(normalizeSupplierId(item.getSupplierId())));
        sku.setCostPrice(SkuCostService.normalize(item.getCostPrice()));
        sku.setTenantId(TenantContext.getTenantId());
        return sku;
    }

    public PageResult<Map<String, Object>> page(long pageNo, long pageSize, Long categoryId, String name) {
        return page(pageNo, pageSize, categoryId, name, null);
    }

    /**
     * 管理端商品分页：名称模糊 + 商品编码精确（编码不模糊匹配，避免 SP0001 命中一片）。
     */
    public PageResult<Map<String, Object>> page(long pageNo, long pageSize, Long categoryId, String name,
                                                String spuNo) {
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<Spu>()
                .eq(categoryId != null, Spu::getCategoryId, categoryId)
                .like(name != null && !name.isBlank(), Spu::getName, name)
                .eq(spuNo != null && !spuNo.isBlank(), Spu::getSpuNo,
                        spuNo == null ? null : spuNo.trim().toUpperCase(Locale.ROOT))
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
        putImages(result, id);
        // 管理端详情看主数据原价（活动价只在买家侧生效），故不传限时折扣；
        // 锁定库存与 SKU 状态只在管理端下发，买家侧 skuToMap 不带（避免内部数据外泄）
        List<Sku> skuList = skuMapper.selectList(new LambdaQueryWrapper<Sku>().eq(Sku::getSpuId, id));
        // 主供应商名称一次 IN 取回（不给每行一次单查）
        Map<Long, Supplier> suppliers = supplierService.byIds(skuList.stream()
                .map(Sku::getSupplierId).filter(Objects::nonNull).toList());
        List<Map<String, Object>> skus = skuList.stream()
                .map(sku -> {
                    Map<String, Object> row = skuToMap(sku, null);
                    row.put("lockedStock", sku.getLockedStock() == null ? 0 : sku.getLockedStock());
                    row.put("status", sku.getStatus());
                    row.put("supplierId", sku.getSupplierId());
                    Supplier supplier = sku.getSupplierId() == null ? null : suppliers.get(sku.getSupplierId());
                    row.put("supplierName", supplier == null ? null : supplier.getName());
                    // 成本价只在管理端下发（买家侧 skuToMap 不带：采购价是内部数据）
                    row.put("costPrice", sku.getCostPrice());
                    return row;
                })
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
        return mallPage(pageNo, pageSize, categoryId, keyword, null);
    }

    /**
     * 买家前台商品分页，支持排序：默认按上新（id 倒序）；{@code sort=sales} 按销量倒序
     * （销量口径为已付款件数，取消/超时不回退），用于首页「热销推荐」。
     */
    public PageResult<Map<String, Object>> mallPage(long pageNo, long pageSize, Long categoryId,
                                                    String keyword, String sort) {
        return mallPage(pageNo, pageSize, categoryId, keyword, null, null, sort);
    }

    /**
     * 买家前台商品分页（M21 搜索与筛选）：关键词同时匹配名称与副标题，价格区间按
     * <b>每个 SPU 的最低 SKU 价</b>过滤（与列表展示价一致），排序支持
     * {@code newest}（默认）/ {@code sales} / {@code priceAsc} / {@code priceDesc}，未知值回落默认。
     */
    public PageResult<Map<String, Object>> mallPage(long pageNo, long pageSize, Long categoryId,
                                                    String keyword, BigDecimal minPrice, BigDecimal maxPrice,
                                                    String sort) {
        String kw = normalizeKeyword(keyword);
        validatePriceRange(minPrice, maxPrice);
        String minPriceSql = minPriceSql();
        List<Long> categoryIds = categoryId == null ? null : categoryAndDescendantIds(categoryId);
        // 总数与取数用两个 wrapper：计数那份不带任何排序（价格排序走 last()，MP 的 count 优化去不掉它），
        // 且同一筛选条件在 TTL 内只算一次（M48-1）
        String countKey = countKey(categoryId, kw, minPrice, maxPrice);
        long total = catalogCountCache.total(countKey,
                () -> spuMapper.selectCount(mallCondition(kw, minPriceSql, minPrice, maxPrice, categoryIds)));
        LambdaQueryWrapper<Spu> wrapper = mallCondition(kw, minPriceSql, minPrice, maxPrice, categoryIds);
        applySort(wrapper, sort, minPriceSql);
        Page<Spu> page = new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_MALL_PAGE_SIZE));
        page.setSearchCount(false);
        List<Spu> spus = spuMapper.selectPage(page, wrapper).getRecords();
        // 缓存总数比本次取数还小，只可能是 TTL 窗口内新上架（或缓存被别的请求写小）：
        // 按「已看到的记录」兜底，避免出现「共 12 件」却返回 13 条这种自相矛盾，并把缓存纠正过来
        long seenTotal = (page.getCurrent() - 1) * page.getSize() + spus.size();
        if (total < seenTotal) {
            total = seenTotal;
            catalogCountCache.raiseTo(countKey, total);
        }
        Map<Long, SpuPrice> prices = pricesBySpuIds(spus.stream().map(Spu::getId).toList());
        List<Map<String, Object>> records = spus.stream().map(spu -> {
            Map<String, Object> map = toMap(spu);
            SpuPrice price = prices.getOrDefault(spu.getId(), SpuPrice.EMPTY);
            map.put("price", price.price());
            map.put("originalPrice", price.originalPrice());
            map.put("promotionActive", price.promotionActive());
            return map;
        }).toList();
        return PageResult.of(total, records);
    }

    /**
     * 买家列表的 where 条件（计数与取数共用）：只用 {@code status=1}、关键词、价格区间与分类子树，
     * <b>不含任何排序</b>，保证 {@code COUNT(*)} 不会因为价格排序而退化成带 ORDER BY 的派生表。
     */
    private LambdaQueryWrapper<Spu> mallCondition(String kw, String minPriceSql, BigDecimal minPrice,
                                                  BigDecimal maxPrice, List<Long> categoryIds) {
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<Spu>()
                .eq(Spu::getStatus, 1);
        if (kw != null) {
            wrapper.and(w -> w.like(Spu::getName, kw).or().like(Spu::getSubTitle, kw));
        }
        applyPriceFilter(wrapper, minPriceSql, minPrice, maxPrice);
        if (categoryIds != null) {
            wrapper.in(Spu::getCategoryId, categoryIds);
        }
        return wrapper;
    }

    /** 排序只在取数时追加：{@code sales} 按已付款件数，价格排序按最低成交价，未知值回落上新。 */
    private void applySort(LambdaQueryWrapper<Spu> wrapper, String sort, String minPriceSql) {
        if ("sales".equalsIgnoreCase(sort)) {
            wrapper.orderByDesc(Spu::getSoldCount).orderByDesc(Spu::getId);
        } else if ("priceAsc".equalsIgnoreCase(sort)) {
            wrapper.last("ORDER BY " + minPriceSql + " ASC, id DESC");
        } else if ("priceDesc".equalsIgnoreCase(sort)) {
            wrapper.last("ORDER BY " + minPriceSql + " DESC, id DESC");
        } else {
            wrapper.orderByDesc(Spu::getId);
        }
    }

    /**
     * 计数缓存的 key：租户 + 筛选条件，**不含 sort/pageNo/pageSize**（总数与它们无关）。
     * 价格用 {@code stripTrailingZeros} 归一，避免 {@code 100} 与 {@code 100.0} 拆成两个 key。
     */
    private String countKey(Long categoryId, String kw, BigDecimal minPrice, BigDecimal maxPrice) {
        return TenantContext.getTenantId()
                + "|" + (categoryId == null ? "-" : categoryId)
                + "|" + (kw == null ? "-" : kw)
                + "|" + (minPrice == null ? "-" : minPrice.stripTrailingZeros().toPlainString())
                + "|" + (maxPrice == null ? "-" : maxPrice.stripTrailingZeros().toPlainString());
    }

    /** 最低 SKU 价表达式（价格筛选与排序共用）。 */
    private String minPriceSql() {
        return minPriceSqlExpression();
    }

    /** 关键词去空白与长度校验；空串按不过滤处理。 */
    private String normalizeKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String kw = keyword.trim();
        if (kw.isEmpty()) {
            return null;
        }
        if (kw.length() > MAX_KEYWORD_LENGTH) {
            throw new BizException("搜索关键词过长，最多 " + MAX_KEYWORD_LENGTH + " 字");
        }
        return kw;
    }

    /** 价格区间校验（先校验再计数，非法参数不写缓存）；允许只给一端。 */
    private void validatePriceRange(BigDecimal minPrice, BigDecimal maxPrice) {
        if ((minPrice != null && minPrice.signum() < 0) || (maxPrice != null && maxPrice.signum() < 0)) {
            throw new BizException("价格区间不合法：价格不能为负数");
        }
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new BizException("价格区间不合法：最低价不能高于最高价");
        }
    }

    /** 价格区间过滤条件（按最低 SKU 价，允许只给一端）。 */
    private void applyPriceFilter(LambdaQueryWrapper<Spu> wrapper, String minPriceSql,
                                  BigDecimal minPrice, BigDecimal maxPrice) {
        if (minPrice != null && maxPrice != null) {
            wrapper.apply(minPriceSql + " BETWEEN {0} AND {1}", minPrice, maxPrice);
        } else if (minPrice != null) {
            wrapper.apply(minPriceSql + " >= {0}", minPrice);
        } else if (maxPrice != null) {
            wrapper.apply(minPriceSql + " <= {0}", maxPrice);
        }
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
        // 相册为空时由前端用 mainImage 兜底单图，后端不造数据（M49）
        putImages(result, id);
        List<Sku> skuList = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                .eq(Sku::getSpuId, id)
                .eq(Sku::getStatus, 1)
                .orderByAsc(Sku::getPrice));
        Map<Long, BigDecimal> originPrices = new HashMap<>();
        skuList.forEach(sku -> originPrices.put(sku.getId(), sku.getPrice()));
        Map<Long, FlashSaleService.FlashPrice> flashPrices = flashSaleService.pricesOf(originPrices);
        List<Map<String, Object>> skus = skuList.stream()
                .map(sku -> skuToMap(sku, flashPrices.get(sku.getId())))
                .sorted((a, b) -> ((BigDecimal) a.get("price")).compareTo((BigDecimal) b.get("price")))
                .toList();
        result.put("skus", skus);
        SpuPrice price = summarize(skuList, flashPrices);
        result.put("price", price.price());
        result.put("originalPrice", price.originalPrice());
        result.put("promotionActive", price.promotionActive());
        return result;
    }

    /** 一个 SPU 的价格摘要：成交价取最低成交价，原价取最低原价，有任一 SKU 命中活动即 promotionActive。 */
    private record SpuPrice(BigDecimal price, BigDecimal originalPrice, boolean promotionActive) {

        static final SpuPrice EMPTY = new SpuPrice(BigDecimal.ZERO, BigDecimal.ZERO, false);
    }

    private Map<Long, SpuPrice> pricesBySpuIds(List<Long> spuIds) {
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                .in(Sku::getSpuId, spuIds)
                .eq(Sku::getStatus, 1));
        Map<Long, BigDecimal> originPrices = new HashMap<>();
        skus.forEach(sku -> originPrices.put(sku.getId(), sku.getPrice()));
        Map<Long, FlashSaleService.FlashPrice> flashPrices = flashSaleService.pricesOf(originPrices);
        Map<Long, List<Sku>> bySpu = new HashMap<>();
        skus.forEach(sku -> bySpu.computeIfAbsent(sku.getSpuId(), k -> new ArrayList<>()).add(sku));
        Map<Long, SpuPrice> result = new HashMap<>();
        bySpu.forEach((spuId, list) -> result.put(spuId, summarize(list, flashPrices)));
        return result;
    }

    private SpuPrice summarize(List<Sku> skus, Map<Long, FlashSaleService.FlashPrice> flashPrices) {
        BigDecimal price = null;
        BigDecimal originalPrice = null;
        boolean active = false;
        for (Sku sku : skus) {
            FlashSaleService.FlashPrice flash = flashPrices.get(sku.getId());
            BigDecimal effective = flash == null ? sku.getPrice() : flash.price();
            if (price == null || effective.compareTo(price) < 0) {
                price = effective;
            }
            if (originalPrice == null || sku.getPrice().compareTo(originalPrice) < 0) {
                originalPrice = sku.getPrice();
            }
            active = active || (flash != null && flash.active());
        }
        if (price == null) {
            return SpuPrice.EMPTY;
        }
        return new SpuPrice(price, originalPrice, active);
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

    /**
     * 详情类响应补相册与详情图（M49）。**列表类接口不调它**——列表只用 `mainImage`，
     * 每页 20 个商品各查一次图片表不划算（与 M48-4「不为省一次查询改结构」同一条取舍）。
     */
    private void putImages(Map<String, Object> target, Long spuId) {
        SpuImageService.SpuImages images = spuImageService.imagesOf(spuId);
        target.put("images", images.images());
        target.put("detailImages", images.detailImages());
    }

    private Map<String, Object> toMap(Spu spu) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", spu.getId());
        map.put("spuNo", spu.getSpuNo());
        map.put("categoryId", spu.getCategoryId());
        map.put("name", spu.getName());
        map.put("subTitle", spu.getSubTitle());
        map.put("mainImage", spu.getMainImage());
        map.put("status", spu.getStatus());
        // 评价聚合：列表卡片与详情页都直接用，避免前端再发一次请求
        map.put("score", spu.getScore() == null ? BigDecimal.ZERO : spu.getScore());
        map.put("commentCount", spu.getCommentCount() == null ? 0 : spu.getCommentCount());
        map.put("soldCount", spu.getSoldCount() == null ? 0 : spu.getSoldCount());
        return map;
    }

    private Map<String, Object> skuToMap(Sku sku, FlashSaleService.FlashPrice flash) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", sku.getId());
        map.put("skuNo", sku.getSkuNo());
        map.put("name", sku.getName());
        map.put("originPrice", sku.getPrice());
        map.put("price", flash == null ? sku.getPrice() : flash.price());
        map.put("stock", sku.getStock());
        if (flash != null && flash.active()) {
            map.put("promoPrice", flash.promoPrice());
            map.put("flashSaleId", flash.saleId());
            map.put("flashSaleName", flash.saleName());
            map.put("flashSaleEndTime", flash.endTime());
        }
        return map;
    }
}
