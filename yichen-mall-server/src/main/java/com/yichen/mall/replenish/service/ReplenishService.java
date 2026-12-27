package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Supplier;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.product.service.SupplierService;
import com.yichen.mall.replenish.dto.ReplenishRequests;
import com.yichen.mall.replenish.dto.ReplenishViews;
import com.yichen.mall.replenish.entity.ReplenishOrder;
import com.yichen.mall.replenish.entity.ReplenishOrderItem;
import com.yichen.mall.replenish.entity.ReplenishRule;
import com.yichen.mall.replenish.mapper.MissingCostRow;
import com.yichen.mall.replenish.mapper.ReplenishOrderItemMapper;
import com.yichen.mall.replenish.mapper.ReplenishOrderMapper;
import com.yichen.mall.replenish.mapper.ReplenishQueryMapper;
import com.yichen.mall.replenish.mapper.ReplenishRuleMapper;
import com.yichen.mall.replenish.mapper.ReplenishSkuRow;
import com.yichen.mall.replenish.mapper.SkuSalesRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 库存预警与补货建议（M55）。
 *
 * <p>三条硬口径：
 * <ol>
 *   <li><b>建议量只有一份算法</b>（{@link #suggestQty}）：预览与生成补货单必须走同一段代码，
 *       禁止两处各算一遍；</li>
 *   <li><b>补货单不改库存</b>：库存唯一写路径仍是 {@code SkuStockService.adjust}（并写
 *       {@code pms_stock_log}），这里只记录采购意向；</li>
 *   <li><b>不信任前端数值</b>：生成时按当前规则与销量重算，前端只表达「要补这些 SKU」。</li>
 * </ol>
 *
 * <p>日均口径：窗口内已付款件数 ÷ 窗口天数，判定只看 {@code oms_order.pay_time} 非空，
 * 与 {@code pms_spu.sold_count} 的「已付款件数」一致（付过就算卖过，取消/超时不回退）。
 */
@Service
public class ReplenishService {

    /** 销售窗口默认天数。 */
    static final int DEFAULT_SALES_DAYS = 30;

    /** 销售窗口与覆盖天数的取值范围（与 DTO 的校验保持一致，服务层再兜一道）。 */
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 90;

    /** 规则默认值（未填时）。 */
    static final int DEFAULT_SAFETY_STOCK = 5;
    static final int DEFAULT_COVER_DAYS = 15;
    static final int DEFAULT_MIN_ORDER_QTY = 1;

    /** 单次生成补货单的 SKU 上限（DTO 也拦了一道）。 */
    static final int MAX_SKUS_PER_ORDER = 200;

    /** 单次批量保存规则的上限。 */
    static final int MAX_RULES_PER_SAVE = 50;

    private static final int MAX_REMARK = 200;
    private static final int SCALE_SALES = 2;
    private static final long DEFAULT_PAGE_SIZE = 10;
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    /** 补货单状态（M56 扩了 3/4，同包与 ReplenishReceiptService 共用）。 */
    static final int STATUS_PENDING = 0;
    static final int STATUS_ORDERED = 1;
    static final int STATUS_CANCELLED = 2;
    static final int STATUS_PARTIAL = 3;
    static final int STATUS_RECEIVED = 4;

    private final ReplenishRuleMapper ruleMapper;
    private final ReplenishOrderMapper orderMapper;
    private final ReplenishOrderItemMapper itemMapper;
    private final ReplenishQueryMapper queryMapper;
    private final CsvCodec csvCodec;
    private final ReplenishReceiptService receiptService;
    private final SupplierService supplierService;
    private final int lowStockThreshold;

    public ReplenishService(ReplenishRuleMapper ruleMapper,
                            ReplenishOrderMapper orderMapper,
                            ReplenishOrderItemMapper itemMapper,
                            ReplenishQueryMapper queryMapper,
                            CsvCodec csvCodec,
                            ReplenishReceiptService receiptService,
                            SupplierService supplierService,
                            @Value("${yichen.mall.dashboard.low-stock-threshold:10}") int lowStockThreshold) {
        this.ruleMapper = ruleMapper;
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.queryMapper = queryMapper;
        this.csvCodec = csvCodec;
        this.receiptService = receiptService;
        this.supplierService = supplierService;
        this.lowStockThreshold = lowStockThreshold;
    }

    // ---------- 规则 ----------

    /**
     * 规则列表：规则 + SKU 编码/名称 + 可售 + 近 30 天日均。
     *
     * <p>{@code keyword} 命中 SKU 编码、SKU 名称或商品名；没有命中的 SKU 时直接返回空页，
     * 不去查规则表（避免「先把全表规则捞出来再过滤」）。
     */
    public PageResult<ReplenishViews.RuleView> rules(String keyword, long pageNo, long pageSize) {
        String kw = trimToNull(keyword);
        List<Long> matched = null;
        if (kw != null) {
            matched = queryMapper.selectSkuRows(kw, null).stream().map(ReplenishSkuRow::skuId).toList();
            if (matched.isEmpty()) {
                return PageResult.empty();
            }
        }
        LambdaQueryWrapper<ReplenishRule> wrapper = new LambdaQueryWrapper<ReplenishRule>()
                .in(matched != null, ReplenishRule::getSkuId, matched)
                .orderByDesc(ReplenishRule::getId);
        Page<ReplenishRule> page = ruleMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        List<ReplenishRule> records = page.getRecords();
        if (records.isEmpty()) {
            return PageResult.of(page.getTotal(), List.of());
        }
        Map<Long, ReplenishSkuRow> skus = skuMap(records.stream().map(ReplenishRule::getSkuId).toList());
        Map<Long, BigDecimal> sales = dailySales(null, DEFAULT_SALES_DAYS);
        List<ReplenishViews.RuleView> views = records.stream().map(rule -> {
            ReplenishSkuRow sku = skus.get(rule.getSkuId());
            return ReplenishViews.RuleView.of(rule,
                    sku == null ? null : sku.skuNo(),
                    sku == null ? null : sku.skuName(),
                    sku == null ? null : sku.spuName(),
                    sku == null ? null : sku.available(),
                    sales.getOrDefault(rule.getSkuId(), BigDecimal.ZERO.setScale(SCALE_SALES)));
        }).toList();
        return PageResult.of(page.getTotal(), views);
    }

    /**
     * 批量保存（按 {@code skuId} upsert）：一条 SKU 只能有一条规则，重复提交直接拒绝。
     */
    @Transactional(rollbackFor = Exception.class)
    public int saveRules(List<ReplenishRequests.RuleItem> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException("至少要有一条补货参数");
        }
        if (items.size() > MAX_RULES_PER_SAVE) {
            throw new BizException("一次最多保存 " + MAX_RULES_PER_SAVE + " 条补货参数");
        }
        Set<Long> seen = new HashSet<>();
        List<Long> skuIds = new ArrayList<>();
        for (ReplenishRequests.RuleItem item : items) {
            if (item.skuId() == null) {
                throw new BizException("SKU 不能为空");
            }
            if (!seen.add(item.skuId())) {
                throw new BizException("同一 SKU 重复提交：" + item.skuId());
            }
            validateRuleNumbers(item.safetyStock(), item.coverDays(), item.minOrderQty());
            if (item.enabled() != null && item.enabled() != 0 && item.enabled() != 1) {
                throw new BizException("启停只能是 0 或 1");
            }
            if (item.inspectRequired() != null && item.inspectRequired() != 0 && item.inspectRequired() != 1) {
                throw new BizException("到货质检只能是 0 或 1");
            }
            validateRemark(item.remark());
            skuIds.add(item.skuId());
        }
        Map<Long, ReplenishSkuRow> skus = skuMap(skuIds);
        for (Long skuId : skuIds) {
            if (!skus.containsKey(skuId)) {
                throw new BizException("SKU " + skuId + " 不存在或已停用");
            }
        }
        Map<Long, ReplenishRule> existing = rulesBySkuIds(skuIds);
        for (ReplenishRequests.RuleItem item : items) {
            ReplenishRule rule = existing.get(item.skuId());
            if (rule == null) {
                ReplenishRule created = new ReplenishRule();
                created.setSkuId(item.skuId());
                created.setSafetyStock(item.safetyStock() == null ? DEFAULT_SAFETY_STOCK : item.safetyStock());
                created.setCoverDays(item.coverDays() == null ? DEFAULT_COVER_DAYS : item.coverDays());
                created.setMinOrderQty(item.minOrderQty() == null ? DEFAULT_MIN_ORDER_QTY : item.minOrderQty());
                created.setEnabled(item.enabled() == null ? 1 : item.enabled());
                created.setInspectRequired(item.inspectRequired() == null ? 0 : item.inspectRequired());
                created.setRemark(trimToNull(item.remark()));
                ruleMapper.insert(created);
            } else {
                LambdaUpdateWrapper<ReplenishRule> update = new LambdaUpdateWrapper<ReplenishRule>()
                        .eq(ReplenishRule::getId, rule.getId())
                        .set(item.safetyStock() != null, ReplenishRule::getSafetyStock, item.safetyStock())
                        .set(item.coverDays() != null, ReplenishRule::getCoverDays, item.coverDays())
                        .set(item.minOrderQty() != null, ReplenishRule::getMinOrderQty, item.minOrderQty())
                        .set(item.enabled() != null, ReplenishRule::getEnabled, item.enabled())
                        .set(item.inspectRequired() != null, ReplenishRule::getInspectRequired,
                                item.inspectRequired())
                        .set(item.remark() != null, ReplenishRule::getRemark, trimToNull(item.remark()));
                ruleMapper.update(null, update);
            }
        }
        return items.size();
    }

    /** 单条修改（只改参数，不改 SKU 绑定；null 字段表示不改）。 */
    @Transactional(rollbackFor = Exception.class)
    public ReplenishViews.RuleView updateRule(Long id, ReplenishRequests.RuleUpdate request) {
        ReplenishRule rule = requireRule(id);
        validateRuleNumbers(request.safetyStock(), request.coverDays(), request.minOrderQty());
        if (request.inspectRequired() != null && request.inspectRequired() != 0 && request.inspectRequired() != 1) {
            throw new BizException("到货质检只能是 0 或 1");
        }
        validateRemark(request.remark());
        LambdaUpdateWrapper<ReplenishRule> update = new LambdaUpdateWrapper<ReplenishRule>()
                .eq(ReplenishRule::getId, rule.getId())
                .set(request.safetyStock() != null, ReplenishRule::getSafetyStock, request.safetyStock())
                .set(request.coverDays() != null, ReplenishRule::getCoverDays, request.coverDays())
                .set(request.minOrderQty() != null, ReplenishRule::getMinOrderQty, request.minOrderQty())
                .set(request.inspectRequired() != null, ReplenishRule::getInspectRequired,
                        request.inspectRequired())
                .set(request.remark() != null, ReplenishRule::getRemark, trimToNull(request.remark()));
        ruleMapper.update(null, update);
        ReplenishRule fresh = ruleMapper.selectById(id);
        ReplenishSkuRow sku = skuMap(List.of(fresh.getSkuId())).get(fresh.getSkuId());
        BigDecimal daily = dailySales(null, DEFAULT_SALES_DAYS)
                .getOrDefault(fresh.getSkuId(), BigDecimal.ZERO.setScale(SCALE_SALES));
        return ReplenishViews.RuleView.of(fresh,
                sku == null ? null : sku.skuNo(),
                sku == null ? null : sku.skuName(),
                sku == null ? null : sku.spuName(),
                sku == null ? null : sku.available(), daily);
    }

    /** 启停：条件更新，0 行说明单子不存在。 */
    @Transactional(rollbackFor = Exception.class)
    public void updateRuleStatus(Long id, int enabled) {
        if (enabled != 0 && enabled != 1) {
            throw new BizException("启停只能是 0 或 1");
        }
        int rows = ruleMapper.update(null, new LambdaUpdateWrapper<ReplenishRule>()
                .eq(ReplenishRule::getId, id)
                .set(ReplenishRule::getEnabled, enabled));
        if (rows == 0) {
            throw new BizException("补货参数不存在：" + id);
        }
    }

    // ---------- 预览 ----------

    /**
     * 实时建议（不落库）。{@code coverDays} 传值时覆盖各 SKU 的规则值（试算用），
     * {@code onlyLow} 只返回「确实缺货」的行。
     */
    public ReplenishViews.PreviewView preview(Integer salesDays, Integer coverDays, String keyword, Boolean onlyLow) {
        int days = normalizeDays(salesDays);
        int overrideCover = coverDays == null ? 0 : normalizeCoverDays(coverDays);
        String kw = trimToNull(keyword);

        List<ReplenishRule> enabledRules = ruleMapper.selectList(new LambdaQueryWrapper<ReplenishRule>()
                .eq(ReplenishRule::getEnabled, 1)
                .orderByAsc(ReplenishRule::getSkuId));
        Set<Long> ruleSkuIds = new LinkedHashSet<>();
        for (ReplenishRule rule : enabledRules) {
            ruleSkuIds.add(rule.getSkuId());
        }
        List<ReplenishSkuRow> skuRows = ruleSkuIds.isEmpty()
                ? List.of()
                : queryMapper.selectSkuRows(kw, new ArrayList<>(ruleSkuIds));
        Map<Long, BigDecimal> sales = dailySales(skuRows.stream().map(ReplenishSkuRow::skuId).toList(), days);
        Map<Long, ReplenishRule> rules = rulesBySkuIds(skuRows.stream().map(ReplenishSkuRow::skuId).toList());
        // 主供应商（M57）：一次 IN 取回名称与启停，停用只提示、不阻断生成
        Map<Long, Supplier> suppliers = suppliersOf(skuRows);

        List<ReplenishViews.PreviewRow> rows = new ArrayList<>();
        int suggestCount = 0;
        int suggestTotal = 0;
        // M61：建议金额只累加「有建议量」的行（qty=0 的行不产生采购金额，也就不算缺价）
        List<BigDecimal> amounts = new ArrayList<>();
        int missingCostCount = 0;
        for (ReplenishSkuRow sku : skuRows) {
            ReplenishRule rule = rules.get(sku.skuId());
            if (rule == null) {
                continue;
            }
            int cover = overrideCover > 0 ? overrideCover : rule.getCoverDays();
            BigDecimal daily = sales.getOrDefault(sku.skuId(), BigDecimal.ZERO.setScale(SCALE_SALES));
            int qty = suggestQty(daily, cover, rule.getSafetyStock(), sku.available(), rule.getMinOrderQty());
            if (qty > 0) {
                suggestCount++;
                suggestTotal += qty;
                amounts.add(PurchaseAmounts.amountOf(qty, sku.costPrice()));
                if (sku.costPrice() == null) {
                    missingCostCount++;
                }
            }
            if (Boolean.TRUE.equals(onlyLow) && qty <= 0) {
                continue;
            }
            Supplier supplier = sku.supplierId() == null ? null : suppliers.get(sku.supplierId());
            rows.add(new ReplenishViews.PreviewRow(sku.skuId(), sku.skuNo(), sku.skuName(), sku.spuName(),
                    sku.available(), daily, cover, rule.getSafetyStock(), rule.getMinOrderQty(), qty, true,
                    sku.supplierId(), supplier == null ? null : supplier.getName(),
                    supplier != null && supplier.getStatus() != null && supplier.getStatus() == Supplier.DISABLED,
                    Integer.valueOf(1).equals(rule.getInspectRequired()) ? 1 : 0,
                    sku.costPrice(), PurchaseAmounts.amountOf(qty, sku.costPrice())));
        }
        rows.sort(Comparator.comparing(ReplenishViews.PreviewRow::suggestQty).reversed()
                .thenComparing(ReplenishViews.PreviewRow::skuId));
        int noRuleLow = lowStockThreshold < 0 ? 0 : queryMapper.countLowStockWithoutRule(lowStockThreshold);
        return new ReplenishViews.PreviewView(suggestCount, suggestTotal, noRuleLow, days, rows,
                PurchaseAmounts.totalOf(amounts), missingCostCount);
    }

    // ---------- 补货单 ----------

    /**
     * 生成补货单：按勾选的 SKU 逐个重算，缺货的才进单子；已有待下单的、库存充足的、没配规则的都进 skipped。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReplenishViews.CreateResult createOrder(ReplenishRequests.OrderCreate request, String operator) {
        List<Long> skuIds = dedupe(request.skuIds());
        if (skuIds.isEmpty()) {
            throw new BizException("请至少选择一个 SKU");
        }
        if (skuIds.size() > MAX_SKUS_PER_ORDER) {
            throw new BizException("一次最多选择 " + MAX_SKUS_PER_ORDER + " 个 SKU");
        }
        int days = normalizeDays(request.salesDays());
        validateRemark(request.remark());

        Map<Long, ReplenishSkuRow> skus = skuMap(skuIds);
        Map<Long, ReplenishRule> rules = rulesBySkuIds(skuIds);
        Map<Long, BigDecimal> sales = dailySales(skuIds, days);
        Set<Long> pendingSkuIds = pendingSkuIds();

        List<ReplenishOrderItem> items = new ArrayList<>();
        List<ReplenishViews.Skipped> skipped = new ArrayList<>();
        for (Long skuId : skuIds) {
            ReplenishSkuRow sku = skus.get(skuId);
            if (sku == null) {
                skipped.add(new ReplenishViews.Skipped(skuId, null, "SKU 不存在或已停用"));
                continue;
            }
            ReplenishRule rule = rules.get(skuId);
            if (rule == null) {
                skipped.add(new ReplenishViews.Skipped(skuId, sku.skuNo(), "未配置补货参数"));
                continue;
            }
            if (pendingSkuIds.contains(skuId)) {
                skipped.add(new ReplenishViews.Skipped(skuId, sku.skuNo(), "已有待下单的补货单"));
                continue;
            }
            BigDecimal daily = sales.getOrDefault(skuId, BigDecimal.ZERO.setScale(SCALE_SALES));
            int qty = suggestQty(daily, rule.getCoverDays(), rule.getSafetyStock(),
                    sku.available(), rule.getMinOrderQty());
            if (qty <= 0) {
                skipped.add(new ReplenishViews.Skipped(skuId, sku.skuNo(), "库存充足，无需补货"));
                continue;
            }
            ReplenishOrderItem item = new ReplenishOrderItem();
            item.setSkuId(skuId);
            item.setSkuNo(sku.skuNo());
            item.setSkuName(sku.skuName());
            item.setSpuName(sku.spuName());
            item.setAvailableStock(sku.available());
            item.setDailySales(daily);
            item.setCoverDays(rule.getCoverDays());
            item.setSafetyStock(rule.getSafetyStock());
            item.setMinOrderQty(rule.getMinOrderQty());
            item.setSuggestQty(qty);
            // M61：成本价在生成这一刻冻结（之后改 SKU 价不回刷历史单）
            item.setCostPrice(sku.costPrice());
            items.add(item);
        }
        if (items.isEmpty()) {
            return new ReplenishViews.CreateResult(null, null, 0, 0, 0, null, List.of(), skipped);
        }
        int totalQty = items.stream().mapToInt(ReplenishOrderItem::getSuggestQty).sum();
        Map<Long, Supplier> suppliers = suppliersOf(skus.values());

        // 按主供应商拆单（M57）：分组顺序 = supplier_id 升序、未指定供应商的一组排最后；
        // 「同 SKU 只允许一张待下单」在分组之前就按 SKU 判过，拆单不会产生漏检
        items.sort(Comparator
                .comparing((ReplenishOrderItem item) -> supplierIdOf(skus, item), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(ReplenishOrderItem::getSkuId));
        Map<Long, List<ReplenishOrderItem>> groups = new LinkedHashMap<>();
        for (ReplenishOrderItem item : items) {
            groups.computeIfAbsent(supplierIdOf(skus, item), key -> new ArrayList<>()).add(item);
        }

        List<ReplenishViews.CreatedOrder> created = new ArrayList<>();
        for (Map.Entry<Long, List<ReplenishOrderItem>> group : groups.entrySet()) {
            Long supplierId = group.getKey();
            List<ReplenishOrderItem> groupItems = group.getValue();
            ReplenishOrder order = new ReplenishOrder();
            order.setReplenishNo(nextReplenishNo());
            Supplier supplier = supplierId == null ? null : suppliers.get(supplierId);
            order.setSupplierId(supplierId);
            order.setSupplierName(supplier == null ? null : supplier.getName());
            order.setItemCount(groupItems.size());
            order.setTotalQty(groupItems.stream().mapToInt(ReplenishOrderItem::getSuggestQty).sum());
            // 建议金额快照：任一明细缺成本价即 null（不给部分和，前端配 missingCostCount 提示）
            order.setTotalAmount(PurchaseAmounts.totalOf(groupItems.stream()
                    .map(item -> PurchaseAmounts.amountOf(item.getSuggestQty(), item.getCostPrice()))
                    .toList()));
            order.setStatus(STATUS_PENDING);
            order.setSalesDays(days);
            // M69：承诺到货日在生成这一刻落库，之后不可改（改交期会让历史准时率悄悄变化）
            order.setExpectedDate(request.expectedDate());
            order.setCreatedBy(operator);
            order.setRemark(trimToNull(request.remark()));
            orderMapper.insert(order);
            for (ReplenishOrderItem item : groupItems) {
                item.setOrderId(order.getId());
                itemMapper.insert(item);
            }
            created.add(new ReplenishViews.CreatedOrder(order.getId(), order.getReplenishNo(),
                    supplierId, order.getSupplierName(), order.getItemCount(), order.getTotalQty()));
        }

        // 兼容旧调用方：只有一张单时顶层仍回填 orderId/replenishNo，多张时交给 orders[]
        boolean single = created.size() == 1;
        String splitHint = single ? null
                : "按供应商拆成 " + created.size() + " 张补货单"
                + (groups.containsKey(null) ? "（其中 1 张未指定供应商）" : "");
        return new ReplenishViews.CreateResult(
                single ? created.get(0).orderId() : null,
                single ? created.get(0).replenishNo() : null,
                items.size(), totalQty, created.size(), splitHint, created, skipped);
    }

    /** 补货单列表（按 id 倒序，`from`/`to` 都是日期且 `to` 含当天）。 */
    public PageResult<ReplenishViews.OrderView> orders(Integer status, LocalDate from, LocalDate to,
                                                       long pageNo, long pageSize) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
        LambdaQueryWrapper<ReplenishOrder> wrapper = new LambdaQueryWrapper<ReplenishOrder>()
                .eq(status != null, ReplenishOrder::getStatus, status)
                .ge(from != null, ReplenishOrder::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, ReplenishOrder::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(ReplenishOrder::getId);
        Page<ReplenishOrder> page = orderMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)), wrapper);
        Map<Long, Integer> missing = missingCostCounts(
                page.getRecords().stream().map(ReplenishOrder::getId).toList());
        return PageResult.of(page.getTotal(),
                page.getRecords().stream()
                        .map(order -> ReplenishViews.OrderView.of(order, missing.getOrDefault(order.getId(), 0)))
                        .toList());
    }

    /** 补货单详情：单头 + 明细（按 SKU 升序）+ 到货记录（最近 20 条，M56）。 */
    public ReplenishViews.OrderDetailView orderDetail(Long id) {
        ReplenishOrder order = requireOrder(id);
        List<ReplenishOrderItem> items = itemMapper.selectList(new LambdaQueryWrapper<ReplenishOrderItem>()
                .eq(ReplenishOrderItem::getOrderId, id)
                .orderByAsc(ReplenishOrderItem::getSkuId));
        // M58：明细带该 SKU 的质检开关，前端据此决定「单输入」还是「合格/让步/拒收」三输入
        Map<Long, ReplenishRule> rules = rulesBySkuIds(
                items.stream().map(ReplenishOrderItem::getSkuId).filter(Objects::nonNull).distinct().toList());
        int missing = (int) items.stream().filter(item -> item.getCostPrice() == null).count();
        Map<Long, BigDecimal> unitPrices = new HashMap<>(items.size() * 2);
        for (ReplenishOrderItem item : items) {
            if (item.getCostPrice() != null) {
                unitPrices.put(item.getId(), item.getCostPrice());
            }
        }
        return new ReplenishViews.OrderDetailView(ReplenishViews.OrderView.of(order, missing),
                items.stream().map(item -> {
                    ReplenishRule rule = rules.get(item.getSkuId());
                    return ReplenishViews.OrderItemView.of(item,
                            rule == null ? null : rule.getInspectRequired());
                }).toList(),
                receiptService.receiptsOf(id, unitPrices));
    }

    /** 标记已下单（只 0→1）。 */
    @Transactional(rollbackFor = Exception.class)
    public ReplenishViews.OrderView markOrdered(Long id, String remark, LocalDate expectedDate, String operator) {
        validateRemark(remark);
        ReplenishOrder order = requireOrder(id);
        if (!Integer.valueOf(STATUS_PENDING).equals(order.getStatus())) {
            throw new BizException("只有待下单的补货单可以标记已下单，当前状态：" + statusLabel(order.getStatus()));
        }
        // M69：交期只能「从空补上一次」，已填过的单不接受不同的新值（改交期会让历史准时率变化）
        LocalDate due = order.getExpectedDate();
        if (due != null && expectedDate != null && !due.equals(expectedDate)) {
            throw new BizException("承诺到货日创建后不可改（当前：" + due + "）");
        }
        LocalDate effectiveDue = due != null ? due : expectedDate;
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<ReplenishOrder>()
                .eq(ReplenishOrder::getId, id)
                .eq(ReplenishOrder::getStatus, STATUS_PENDING)
                .set(ReplenishOrder::getStatus, STATUS_ORDERED)
                .set(ReplenishOrder::getOrderedBy, operator)
                .set(ReplenishOrder::getOrderedAt, LocalDateTime.now())
                .set(due == null && effectiveDue != null, ReplenishOrder::getExpectedDate, effectiveDue)
                .set(remark != null, ReplenishOrder::getRemark, trimToNull(remark)));
        if (rows == 0) {
            throw new BizException("补货单状态已被其他操作改变，请刷新后重试");
        }
        return ReplenishViews.OrderView.of(requireOrder(id), missingCostCounts(List.of(id)).getOrDefault(id, 0));
    }

    /** 取消（只 0→2）。 */
    @Transactional(rollbackFor = Exception.class)
    public ReplenishViews.OrderView cancel(Long id, String remark) {
        validateRemark(remark);
        ReplenishOrder order = requireOrder(id);
        if (!Integer.valueOf(STATUS_PENDING).equals(order.getStatus())) {
            throw new BizException("只有待下单的补货单可以取消，当前状态：" + statusLabel(order.getStatus()));
        }
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<ReplenishOrder>()
                .eq(ReplenishOrder::getId, id)
                .eq(ReplenishOrder::getStatus, STATUS_PENDING)
                .set(ReplenishOrder::getStatus, STATUS_CANCELLED)
                .set(remark != null, ReplenishOrder::getRemark, trimToNull(remark)));
        if (rows == 0) {
            throw new BizException("补货单状态已被其他操作改变，请刷新后重试");
        }
        return ReplenishViews.OrderView.of(requireOrder(id), missingCostCounts(List.of(id)).getOrDefault(id, 0));
    }

    /** 明细导出（10 列，UTF-8 BOM）。 */
    public byte[] exportCsv(Long id) {
        ReplenishViews.OrderDetailView detail = orderDetail(id);
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("replenishNo", "skuNo", "skuName", "spuName", "availableStock",
                "dailySales", "coverDays", "safetyStock", "minOrderQty", "suggestQty"));
        for (ReplenishViews.OrderItemView item : detail.items()) {
            rows.add(List.of(
                    detail.order().replenishNo(),
                    nullToEmpty(item.skuNo()),
                    nullToEmpty(item.skuName()),
                    nullToEmpty(item.spuName()),
                    String.valueOf(item.availableStock() == null ? 0 : item.availableStock()),
                    item.dailySales() == null ? "0.00" : item.dailySales().toPlainString(),
                    String.valueOf(item.coverDays() == null ? 0 : item.coverDays()),
                    String.valueOf(item.safetyStock() == null ? 0 : item.safetyStock()),
                    String.valueOf(item.minOrderQty() == null ? 0 : item.minOrderQty()),
                    String.valueOf(item.suggestQty() == null ? 0 : item.suggestQty())));
        }
        return (CsvCodec.BOM + csvCodec.build(rows)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * 批量取「缺成本价的明细行数」（M61）：一次 IN 覆盖当前页/当前单，缺省 0。
     *
     * <p>包内可见，{@code ReplenishReceiptService} 登记到货后返回单头时复用同一份计数口径。
     */
    Map<Long, Integer> missingCostCounts(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> counts = new HashMap<>();
        for (MissingCostRow row : itemMapper.countMissingCost(orderIds)) {
            if (row.orderId() != null && row.rowCount() != null) {
                counts.put(row.orderId(), row.rowCount());
            }
        }
        return counts;
    }

    // ---------- 算法 ----------

    /**
     * 建议补货量（唯一实现）。
     *
     * <p>{@code target = ceil(日均 × 覆盖天数) + 安全库存}；{@code 建议 = ceil(target − 可售)}；
     * 不足起订量按起订量取整（{@code ceil(建议 ÷ 起订量) × 起订量}）；不缺货返回 0。
     */
    static int suggestQty(BigDecimal dailySales, int coverDays, int safetyStock,
                          int availableStock, int minOrderQty) {
        int cover = Math.max(coverDays, MIN_DAYS);
        int safety = Math.max(safetyStock, 0);
        int moq = Math.max(minOrderQty, 1);
        BigDecimal daily = dailySales == null ? BigDecimal.ZERO : dailySales;
        int demand = daily.multiply(BigDecimal.valueOf(cover))
                .setScale(0, RoundingMode.CEILING).intValue();
        int target = demand + safety;
        int raw = target - availableStock;
        if (raw <= 0) {
            return 0;
        }
        int times = (int) Math.ceil((double) raw / moq);
        return times * moq;
    }

    // ---------- 内部 ----------

    /** 窗口内每个 SKU 的日均销量（保留 2 位 HALF_UP）。 */
    private Map<Long, BigDecimal> dailySales(List<Long> skuIds, int days) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusDays(days);
        List<SkuSalesRow> rows = queryMapper.sumPaidQuantityBySku(from, to);
        Set<Long> filter = skuIds == null ? null : new HashSet<>(skuIds);
        Map<Long, BigDecimal> result = new HashMap<>();
        for (SkuSalesRow row : rows) {
            if (filter != null && !filter.contains(row.skuId())) {
                continue;
            }
            int qty = row.quantity() == null ? 0 : row.quantity();
            result.put(row.skuId(), BigDecimal.valueOf(qty)
                    .divide(BigDecimal.valueOf(days), SCALE_SALES, RoundingMode.HALF_UP));
        }
        return result;
    }

    /** SKU 行里出现的主供应商（一次 IN，空集合返回空 Map）。 */
    private Map<Long, Supplier> suppliersOf(Collection<ReplenishSkuRow> rows) {
        return supplierService.byIds(rows.stream().map(ReplenishSkuRow::supplierId)
                .filter(Objects::nonNull).distinct().toList());
    }

    /** 明细行所属供应商（未指定时返回 null，用于拆单分组）。 */
    private static Long supplierIdOf(Map<Long, ReplenishSkuRow> skus, ReplenishOrderItem item) {
        ReplenishSkuRow sku = skus.get(item.getSkuId());
        return sku == null ? null : sku.supplierId();
    }

    private Map<Long, ReplenishSkuRow> skuMap(List<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ReplenishSkuRow> map = new LinkedHashMap<>();
        for (ReplenishSkuRow row : queryMapper.selectSkuRows(null, skuIds)) {
            map.put(row.skuId(), row);
        }
        return map;
    }

    private Map<Long, ReplenishRule> rulesBySkuIds(List<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return Map.of();
        }
        List<ReplenishRule> rules = ruleMapper.selectList(new LambdaQueryWrapper<ReplenishRule>()
                .in(ReplenishRule::getSkuId, skuIds));
        Map<Long, ReplenishRule> map = new HashMap<>();
        for (ReplenishRule rule : rules) {
            map.put(rule.getSkuId(), rule);
        }
        return map;
    }

    /** 已有「待下单」补货单覆盖的 SKU（同 SKU 不并排两张）。 */
    private Set<Long> pendingSkuIds() {
        List<ReplenishOrder> pending = orderMapper.selectList(new LambdaQueryWrapper<ReplenishOrder>()
                .eq(ReplenishOrder::getStatus, STATUS_PENDING));
        if (pending.isEmpty()) {
            return Set.of();
        }
        List<Long> ids = pending.stream().map(ReplenishOrder::getId).toList();
        Set<Long> skuIds = new HashSet<>();
        for (ReplenishOrderItem item : itemMapper.selectList(new LambdaQueryWrapper<ReplenishOrderItem>()
                .in(ReplenishOrderItem::getOrderId, ids))) {
            skuIds.add(item.getSkuId());
        }
        return skuIds;
    }

    /** 单号：{@code RP + yyyyMMdd + 6 位当日序号}；撞号顺延（同 M51 结算单的做法）。 */
    private String nextReplenishNo() {
        String prefix = "RP" + LocalDate.now().format(DAY);
        long seq = orderMapper.selectCount(new LambdaQueryWrapper<ReplenishOrder>()
                .likeRight(ReplenishOrder::getReplenishNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = orderMapper.selectCount(new LambdaQueryWrapper<ReplenishOrder>()
                    .eq(ReplenishOrder::getReplenishNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("补货单号生成失败，请重试");
    }

    private ReplenishRule requireRule(Long id) {
        ReplenishRule rule = id == null ? null : ruleMapper.selectById(id);
        if (rule == null) {
            throw new BizException("补货参数不存在：" + id);
        }
        return rule;
    }

    private ReplenishOrder requireOrder(Long id) {
        ReplenishOrder order = id == null ? null : orderMapper.selectById(id);
        if (order == null) {
            throw new BizException("补货单不存在：" + id);
        }
        return order;
    }

    private static void validateRuleNumbers(Integer safetyStock, Integer coverDays, Integer minOrderQty) {
        if (safetyStock != null && safetyStock < 0) {
            throw new BizException("安全库存不能为负数");
        }
        if (coverDays != null && (coverDays < MIN_DAYS || coverDays > MAX_DAYS)) {
            throw new BizException("覆盖天数必须在 " + MIN_DAYS + "~" + MAX_DAYS + " 天之间");
        }
        if (minOrderQty != null && (minOrderQty < 1 || minOrderQty > 9999)) {
            throw new BizException("起订量必须在 1~9999 之间");
        }
    }

    private static void validateRemark(String remark) {
        if (remark != null && remark.trim().length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }
    }

    private static int normalizeDays(Integer salesDays) {
        if (salesDays == null) {
            return DEFAULT_SALES_DAYS;
        }
        if (salesDays < MIN_DAYS || salesDays > MAX_DAYS) {
            throw new BizException("销售窗口必须在 " + MIN_DAYS + "~" + MAX_DAYS + " 天之间");
        }
        return salesDays;
    }

    private static int normalizeCoverDays(int coverDays) {
        if (coverDays < MIN_DAYS || coverDays > MAX_DAYS) {
            throw new BizException("覆盖天数必须在 " + MIN_DAYS + "~" + MAX_DAYS + " 天之间");
        }
        return coverDays;
    }

    private static List<Long> dedupe(List<Long> ids) {
        if (ids == null) {
            return List.of();
        }
        Set<Long> seen = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                seen.add(id);
            }
        }
        return new ArrayList<>(seen);
    }

    private static String statusLabel(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case STATUS_PENDING -> "待下单";
            case STATUS_ORDERED -> "已下单";
            case STATUS_CANCELLED -> "已取消";
            default -> "未知";
        };
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
