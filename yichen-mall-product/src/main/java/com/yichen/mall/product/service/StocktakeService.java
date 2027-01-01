package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.product.dto.StocktakeCounts;
import com.yichen.mall.product.dto.StocktakeMonthDiff;
import com.yichen.mall.product.dto.StocktakeReasonRows;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.entity.Stocktake;
import com.yichen.mall.product.entity.StocktakeItem;
import com.yichen.mall.product.entity.StocktakeReason;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.product.mapper.StocktakeItemMapper;
import com.yichen.mall.product.mapper.StocktakeMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 库存盘点单（M62）：账面快照 → 实盘 → 审核 → 按差异调整库存。
 *
 * <p>六条硬口径：
 * <ol>
 *   <li><b>账面是快照</b>：{@code book_qty} 生成时写定，之后 {@code pms_sku.stock} 怎么变都不回刷；</li>
 *   <li><b>确认按差异量调整</b>：{@code countAdjust(skuId, counted − book)}，不是 SET 到实盘，
 *       否则快照到确认之间的正常出库/入库会被吞掉；</li>
 *   <li><b>零差异不写流水</b>：{@code diff = 0} 的行不进库存也不留流水（0 件流水是噪音，同 M58 全拒收行）；</li>
 *   <li><b>状态只走条件 UPDATE</b>：submit（{@code status=1}）、confirm（{@code status=2}）、
 *       cancel（{@code status in (1,2)}）都是条件更新，0 行回查现值决定幂等返回还是报错；</li>
 *   <li><b>确认整单一个事务</b>：任一 SKU 盘亏后库存不足就全滚（盘点是「一张单一个结论」，
 *       不做部分成功，与 M45 批量售后相反）；</li>
 *   <li><b>差异/盘盈/盘亏都不落列</b>：一律 {@code counted − book} 现算，避免「改实盘忘改差异」。</li>
 * </ol>
 */
@Service
public class StocktakeService {

    /** 单张盘点单的明细行数上限：真实大库按分类分批盘（ERP 常规做法）。 */
    static final int MAX_ITEMS = 2000;

    /** 手工选 SKU 的上限（与 DTO 一致，服务层再兜一道）。 */
    static final int MAX_SKU_PICK = 500;

    private static final int MIN_NAME = 2;

    private static final int MAX_NAME = 64;

    private static final int MAX_REASON = 100;

    private static final int MAX_REMARK = 255;

    private static final int MAX_KEYWORD = 32;

    private static final long DEFAULT_PAGE_SIZE = 10;

    /** 盘亏预检一次最多报几个 SKU（再多就只给数量）。 */
    private static final int MAX_LACK_HINTS = 5;

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    /** 归因汇总的方向入参（与 M63 排行同一套取值）。 */
    private static final String DIRECTION_GAIN = "gain";

    private static final String DIRECTION_LOSS = "loss";

    private static final List<String> EXPORT_HEADERS =
            List.of("stocktakeNo", "skuNo", "skuName", "spuName", "bookQty", "countedQty", "diffQty");

    private final StocktakeMapper stocktakeMapper;
    private final StocktakeItemMapper itemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final CategoryService categoryService;
    private final SkuStockService skuStockService;
    private final StocktakeReasonService stocktakeReasonService;
    private final CsvCodec csvCodec;

    public StocktakeService(StocktakeMapper stocktakeMapper,
                            StocktakeItemMapper itemMapper,
                            SkuMapper skuMapper,
                            SpuMapper spuMapper,
                            CategoryService categoryService,
                            SkuStockService skuStockService,
                            StocktakeReasonService stocktakeReasonService,
                            CsvCodec csvCodec) {
        this.stocktakeMapper = stocktakeMapper;
        this.itemMapper = itemMapper;
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.categoryService = categoryService;
        this.skuStockService = skuStockService;
        this.stocktakeReasonService = stocktakeReasonService;
        this.csvCodec = csvCodec;
    }

    // ---------------------------------------------------------------- 查询

    /** 列表：状态 + 关键词（单号/名称），按 id 倒序；差异列按明细现算。 */
    public PageResult<StocktakeViews.ListRow> page(Integer status, String keyword,
                                                   long pageNo, long pageSize) {
        LambdaQueryWrapper<Stocktake> wrapper = new LambdaQueryWrapper<>();
        if (status != null) {
            wrapper.eq(Stocktake::getStatus, status);
        }
        String kw = trimToNull(keyword);
        if (kw != null) {
            if (kw.length() > MAX_KEYWORD) {
                throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
            }
            wrapper.and(w -> w.like(Stocktake::getStocktakeNo, kw).or().like(Stocktake::getName, kw));
        }
        wrapper.orderByDesc(Stocktake::getId);
        Page<Stocktake> page = stocktakeMapper.selectPage(
                new Page<>(PageQuery.pageNo(pageNo), PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE)),
                wrapper);
        List<Stocktake> records = page.getRecords();
        Map<Long, StocktakeCounts> counts = summarize(records.stream().map(Stocktake::getId).toList());
        List<StocktakeViews.ListRow> rows = records.stream()
                .map(entity -> toListRow(entity, counts.get(entity.getId())))
                .toList();
        return PageResult.of(page.getTotal(), rows);
    }

    /** KPI：盘点中 / 待审核 / 本月已完成 / 本月盘盈盘亏件数。 */
    public StocktakeViews.Summary summary() {
        long counting = countByStatus(Stocktake.STATUS_COUNTING);
        long pending = countByStatus(Stocktake.STATUS_PENDING);
        LocalDateTime monthStart = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        long finished = stocktakeMapper.selectCount(new LambdaQueryWrapper<Stocktake>()
                .eq(Stocktake::getStatus, Stocktake.STATUS_FINISHED)
                .ge(Stocktake::getFinishedAt, monthStart));
        StocktakeMonthDiff diff = itemMapper.monthDiff(monthStart);
        return new StocktakeViews.Summary(counting, pending, finished,
                diff == null || diff.gainQty() == null ? 0L : diff.gainQty(),
                diff == null || diff.lossQty() == null ? 0L : diff.lossQty());
    }

    /** 详情：单头 + 汇总（按明细内存现算）+ 明细（带当前库存）。 */
    public StocktakeViews.Detail detail(Long id) {
        Stocktake entity = require(id);
        List<StocktakeItem> items = itemsOf(id);
        Map<Long, Integer> stockById = currentStockOf(items);
        List<StocktakeViews.ItemView> views = items.stream()
                .map(item -> StocktakeViews.ItemView.of(item, stockById.get(item.getSkuId())))
                .toList();
        int[] sums = sumsOf(items);
        return new StocktakeViews.Detail(entity.getId(), entity.getStocktakeNo(), entity.getName(),
                entity.getScope(), StocktakeViews.scopeLabelOf(entity.getScope()), entity.getScopeRef(),
                entity.getStatus(), StocktakeViews.labelOf(entity.getStatus()),
                entity.getItemCount(), sums[0], sums[1], sums[2], sums[3],
                entity.getCreatedBy(), entity.getSubmittedBy(), entity.getCanceledBy(),
                entity.getStartedAt(), entity.getSubmittedAt(), entity.getFinishedAt(),
                entity.getCanceledAt(), entity.getRemark(), views);
    }

    // ---------------------------------------------------------------- 写

    /** 建单：按范围生成账面快照（同一事务写单头与明细）。 */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.CreateResult create(StocktakeRequests.Create request, String operator) {
        String name = requireName(request.name());
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }
        int scope = request.scope() == null ? Stocktake.SCOPE_ALL : request.scope();
        ScopePick pick = pickSkus(scope, request.categoryId(), request.skuIds());
        if (pick.skus().isEmpty()) {
            throw new BizException("该范围下没有可盘点的 SKU，请换范围或先启用商品");
        }
        if (pick.skus().size() > MAX_ITEMS) {
            throw new BizException("盘点范围过大（" + pick.skus().size() + " 行），请缩小分类或减少 SKU");
        }

        Stocktake entity = new Stocktake();
        entity.setStocktakeNo(nextNo());
        entity.setName(name);
        entity.setScope(scope);
        entity.setScopeRef(pick.scopeRef());
        entity.setStatus(Stocktake.STATUS_COUNTING);
        entity.setItemCount(pick.skus().size());
        entity.setCountedCount(0);
        entity.setCreatedBy(operator);
        entity.setStartedAt(LocalDateTime.now());
        entity.setRemark(remark);
        entity.setTenantId(TenantContext.getTenantId());
        stocktakeMapper.insert(entity);

        Map<Long, String> spuNames = spuNamesOf(pick.skus());
        for (Sku sku : pick.skus()) {
            StocktakeItem item = new StocktakeItem();
            item.setStocktakeId(entity.getId());
            item.setSkuId(sku.getId());
            item.setSkuNo(sku.getSkuNo());
            item.setSkuName(nz(sku.getName()));
            item.setSpuName(spuNames.get(sku.getSpuId()));
            item.setBookQty(nz(sku.getStock()));
            item.setTenantId(TenantContext.getTenantId());
            itemMapper.insert(item);
        }
        return new StocktakeViews.CreateResult(entity.getId(), entity.getStocktakeNo(),
                entity.getItemCount(), entity.getStatus(),
                StocktakeViews.labelOf(entity.getStatus()));
    }

    /** 批量保存实盘：只覆盖传进来的行，可多次保存。 */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.Detail saveCounts(Long id, StocktakeRequests.CountBatch request, String operator) {
        Stocktake entity = require(id);
        if (!Integer.valueOf(Stocktake.STATUS_COUNTING).equals(entity.getStatus())) {
            throw new BizException("只有盘点中的单据可以修改实盘，当前状态："
                    + StocktakeViews.labelOf(entity.getStatus()));
        }
        Map<Long, StocktakeRequests.CountItem> wanted = new LinkedHashMap<>();
        for (StocktakeRequests.CountItem item : request.items()) {
            if (item == null || item.itemId() == null) {
                throw new BizException("请选择要填实盘的明细行");
            }
            if (wanted.putIfAbsent(item.itemId(), item) != null) {
                throw new BizException("同一明细行只能填一次：" + item.itemId());
            }
        }
        Map<Long, StocktakeItem> rows = itemsOf(id).stream()
                .collect(Collectors.toMap(StocktakeItem::getId, item -> item));
        for (Map.Entry<Long, StocktakeRequests.CountItem> entry : wanted.entrySet()) {
            StocktakeItem row = rows.get(entry.getKey());
            if (row == null) {
                throw new BizException("盘点明细不存在：" + entry.getKey());
            }
            String reason = trimToNull(entry.getValue().reason());
            if (reason != null && reason.length() > MAX_REASON) {
                throw new BizException("差异原因最多 " + MAX_REASON + " 字");
            }
            itemMapper.update(null, new LambdaUpdateWrapper<StocktakeItem>()
                    .eq(StocktakeItem::getId, entry.getKey())
                    .eq(StocktakeItem::getStocktakeId, id)
                    .set(StocktakeItem::getCountedQty, entry.getValue().countedQty())
                    .set(StocktakeItem::getReason, reason));
        }
        long counted = itemMapper.selectCount(new LambdaQueryWrapper<StocktakeItem>()
                .eq(StocktakeItem::getStocktakeId, id)
                .isNotNull(StocktakeItem::getCountedQty));
        stocktakeMapper.update(null, new LambdaUpdateWrapper<Stocktake>()
                .eq(Stocktake::getId, id)
                .eq(Stocktake::getStatus, Stocktake.STATUS_COUNTING)
                .set(Stocktake::getCountedCount, (int) counted));
        return detail(id);
    }

    /** 提交待审核：每行都必须有实盘。 */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.Detail submit(Long id, String operator) {
        Stocktake entity = require(id);
        if (!Integer.valueOf(Stocktake.STATUS_COUNTING).equals(entity.getStatus())) {
            if (Integer.valueOf(Stocktake.STATUS_PENDING).equals(entity.getStatus())) {
                return detail(id);
            }
            throw new BizException("只有盘点中的单据可以提交，当前状态："
                    + StocktakeViews.labelOf(entity.getStatus()));
        }
        long missing = itemMapper.selectCount(new LambdaQueryWrapper<StocktakeItem>()
                .eq(StocktakeItem::getStocktakeId, id)
                .isNull(StocktakeItem::getCountedQty));
        if (missing > 0) {
            throw new BizException("还有 " + missing + " 行没有实盘，请填完再提交");
        }
        int rows = stocktakeMapper.update(null, new LambdaUpdateWrapper<Stocktake>()
                .eq(Stocktake::getId, id)
                .eq(Stocktake::getStatus, Stocktake.STATUS_COUNTING)
                .set(Stocktake::getStatus, Stocktake.STATUS_PENDING)
                .set(Stocktake::getSubmittedBy, operator)
                .set(Stocktake::getSubmittedAt, LocalDateTime.now())
                .set(Stocktake::getCountedCount, nz(entity.getItemCount())));
        if (rows == 0) {
            Stocktake latest = require(id);
            if (Integer.valueOf(Stocktake.STATUS_PENDING).equals(latest.getStatus())) {
                return detail(id);
            }
            throw new BizException("单据已被其他操作处理，请刷新后重试");
        }
        return detail(id);
    }

    /** 确认调整：{@code 2 → 3}，逐 SKU 按差异量调库存 + 写盘点调整流水（整单一个事务）。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.STOCK, action = "stocktake.confirm", name = "盘点入账",
            targetType = "stocktake")
    public StocktakeViews.Detail confirm(Long id, String operator) {
        Stocktake entity = require(id);
        if (Integer.valueOf(Stocktake.STATUS_FINISHED).equals(entity.getStatus())) {
            AuditContext.summary("盘点单「" + entity.getStocktakeNo() + "」已是完成状态，本次未调整库存");
            AuditContext.target(id, entity.getStocktakeNo());
            return detail(id);
        }
        // 先抢状态再动库存：抢不到就什么都不写（并发下另一个请求已经在调）
        int rows = stocktakeMapper.update(null, new LambdaUpdateWrapper<Stocktake>()
                .eq(Stocktake::getId, id)
                .eq(Stocktake::getStatus, Stocktake.STATUS_PENDING)
                .set(Stocktake::getStatus, Stocktake.STATUS_FINISHED)
                .set(Stocktake::getFinishedAt, LocalDateTime.now()));
        if (rows == 0) {
            Stocktake latest = require(id);
            if (Integer.valueOf(Stocktake.STATUS_FINISHED).equals(latest.getStatus())) {
                AuditContext.summary("盘点单「" + latest.getStocktakeNo() + "」已被并发确认，本次未调整库存");
                AuditContext.target(id, latest.getStocktakeNo());
                return detail(id);
            }
            throw new BizException("只有待审核的单据可以确认，当前状态："
                    + StocktakeViews.labelOf(latest.getStatus()));
        }

        List<StocktakeItem> items = itemsOf(id);
        requireEnoughStock(items);
        int diffRows = 0;
        int net = 0;
        for (StocktakeItem item : items) {
            int diff = diffOf(item);
            if (diff == 0) {
                continue;
            }
            String remark = item.getReason() == null || item.getReason().isBlank()
                    ? "盘点差异" : item.getReason();
            skuStockService.countAdjust(item.getSkuId(), diff, entity.getStocktakeNo(), operator, remark);
            diffRows++;
            net += diff;
        }
        AuditContext.summary("盘点单「" + entity.getStocktakeNo() + "」入账，" + diffRows
                + " 行有差异，净变化 " + (net > 0 ? "+" + net : String.valueOf(net)) + " 件");
        AuditContext.target(id, entity.getStocktakeNo());
        AuditContext.detail("itemCount", items.size());
        AuditContext.detail("diffRows", diffRows);
        AuditContext.detail("netChange", net);
        return detail(id);
    }

    /** 取消：{@code 1/2 → 4}，不动库存、不改明细。 */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.Detail cancel(Long id, String operator) {
        Stocktake entity = require(id);
        if (Integer.valueOf(Stocktake.STATUS_CANCELED).equals(entity.getStatus())) {
            return detail(id);
        }
        int rows = stocktakeMapper.update(null, new LambdaUpdateWrapper<Stocktake>()
                .eq(Stocktake::getId, id)
                .in(Stocktake::getStatus, Stocktake.STATUS_COUNTING, Stocktake.STATUS_PENDING)
                .set(Stocktake::getStatus, Stocktake.STATUS_CANCELED)
                .set(Stocktake::getCanceledBy, operator)
                .set(Stocktake::getCanceledAt, LocalDateTime.now()));
        if (rows == 0) {
            Stocktake latest = require(id);
            if (Integer.valueOf(Stocktake.STATUS_CANCELED).equals(latest.getStatus())) {
                return detail(id);
            }
            throw new BizException("只有盘点中或待审核的单据可以取消，当前状态："
                    + StocktakeViews.labelOf(latest.getStatus()));
        }
        return detail(id);
    }

    // ---------------------------------------------------------------- M64 差异归因

    /**
     * 逐行归因：只写 {@code reason_code}，不碰数量、不动 {@code pms_sku.stock}、不写流水、不改单据状态。
     *
     * <p>三条口径：
     * <ol>
     *   <li>允许 {@code 1/2/3} 三种状态——<b>已完成单也能后补</b>（归因通常在入账一周后才查清）；</li>
     *   <li>只有「已盘且有差异」的行可归因：零差异与未盘行一律拒（归因是解释差异，不是给全表打标签）；</li>
     *   <li>整批一个事务：任一行不合法整批回滚（归因是一次操作，不该像 M45 批量售后那样半成功）。</li>
     * </ol>
     * {@code reasonCode} 传空串 / null 表示<b>清空归类</b>，清空不做字典校验。
     */
    @Transactional(rollbackFor = Exception.class)
    public StocktakeViews.Detail saveReasons(Long id, StocktakeRequests.ReasonBatch request) {
        Stocktake entity = require(id);
        if (Integer.valueOf(Stocktake.STATUS_CANCELED).equals(entity.getStatus())) {
            throw new BizException("已取消的盘点单不能归因");
        }
        Map<Long, String> wanted = new LinkedHashMap<>();
        for (StocktakeRequests.ItemReason item : request.items()) {
            if (item == null || item.itemId() == null) {
                throw new BizException("请选择要归因的明细行");
            }
            if (wanted.putIfAbsent(item.itemId(), item.reasonCode()) != null) {
                throw new BizException("同一明细行只能归因一次：" + item.itemId());
            }
        }
        Map<Long, StocktakeItem> rows = itemsOf(id).stream()
                .collect(Collectors.toMap(StocktakeItem::getId, item -> item));
        for (Map.Entry<Long, String> entry : wanted.entrySet()) {
            StocktakeItem row = rows.get(entry.getKey());
            if (row == null) {
                throw new BizException("盘点明细不存在：" + entry.getKey());
            }
            if (row.getCountedQty() == null) {
                throw new BizException(nameOf(row) + "还没盘，无法归因");
            }
            int diff = diffOf(row);
            if (diff == 0) {
                throw new BizException(nameOf(row) + "没有差异，无需归因");
            }
            String code = StocktakeReasonService.normalizeCode(entry.getValue());
            if (code != null) {
                code = stocktakeReasonService.resolveForAssign(code, diff);
            }
            itemMapper.update(null, new LambdaUpdateWrapper<StocktakeItem>()
                    .eq(StocktakeItem::getId, entry.getKey())
                    .eq(StocktakeItem::getStocktakeId, id)
                    .set(StocktakeItem::getReasonCode, code));
        }
        return detail(id);
    }

    /**
     * 归因汇总（纯读）：按原因分组的行数与件数 + 未归因合计。
     *
     * <p>计入条件与 {@code StocktakeTrendService#trend} <b>完全一致</b>（{@code status = 3} + 已盘 +
     * 差异现算 + {@code finished_at} 区间），所以同区间的件数合计必然等于该方向 trend 的合计——
     * e2e 交叉断言守住这条，防两套口径。
     */
    public StocktakeViews.ReasonSummaryView reasonSummary(Integer months, String direction) {
        int normalized = StocktakeTrendService.normalizeMonths(months);
        StocktakeTrendService.StocktakeTrendRange range =
                StocktakeTrendService.StocktakeTrendRange.of(normalized);
        String dir = DIRECTION_GAIN.equalsIgnoreCase(direction) ? DIRECTION_GAIN : DIRECTION_LOSS;
        Map<String, String> names = new HashMap<>();
        for (StocktakeReason reason : stocktakeReasonService.listAll()) {
            names.put(reason.getCode(), reason.getName());
        }
        long totalLines = 0;
        long totalQty = 0;
        long unclassifiedLines = 0;
        long unclassifiedQty = 0;
        List<StocktakeViews.ReasonSummaryRow> rows = new ArrayList<>();
        for (StocktakeReasonRows.ReasonBucket bucket
                : itemMapper.reasonBuckets(range.from(), range.to(), dir)) {
            long lines = nzLong(bucket.lineCount());
            long qty = nzLong(bucket.qty());
            totalLines += lines;
            totalQty += qty;
            String code = nz(bucket.reasonCode());
            if (code.isEmpty()) {
                unclassifiedLines += lines;
                unclassifiedQty += qty;
                continue;
            }
            // 字典只启停不删除，正常不会缺名；缺失回退编码本身，不隐藏成「其他」
            rows.add(new StocktakeViews.ReasonSummaryRow(code, names.getOrDefault(code, code), lines, qty));
        }
        rows.sort(Comparator.comparingLong((StocktakeViews.ReasonSummaryRow row) -> -row.qty())
                .thenComparingLong(row -> -row.lines())
                .thenComparing(StocktakeViews.ReasonSummaryRow::reasonCode));
        return new StocktakeViews.ReasonSummaryView(normalized, dir, range.fromDate(), range.toDate(),
                totalLines, totalQty, rows,
                new StocktakeViews.Unclassified(unclassifiedLines, unclassifiedQty));
    }

    // ---------------------------------------------------------------- 导出

    /** 导出明细：{@code stocktakeNo,skuNo,skuName,spuName,bookQty,countedQty,diffQty}，未盘两列留空。 */
    public byte[] exportCsv(Long id) {
        Stocktake entity = require(id);
        List<List<String>> rows = new ArrayList<>();
        rows.add(EXPORT_HEADERS);
        for (StocktakeItem item : itemsOf(id)) {
            Integer counted = item.getCountedQty();
            rows.add(List.of(
                    nz(entity.getStocktakeNo()),
                    nz(item.getSkuNo()),
                    nz(item.getSkuName()),
                    nz(item.getSpuName()),
                    String.valueOf(nz(item.getBookQty())),
                    counted == null ? "" : String.valueOf(counted),
                    counted == null ? "" : String.valueOf(diffOf(item))));
        }
        return withBom(csvCodec.build(rows));
    }

    /** 导出文件名：{@code stocktake-{单号}-yyyyMMdd-HHmm.csv}。 */
    public String exportFileName(Long id) {
        Stocktake entity = require(id);
        return CsvDownload.stamped("stocktake-" + entity.getStocktakeNo());
    }

    // ---------------------------------------------------------------- 内部

    /** 范围选择结果：SKU 列表（已按展示顺序排好）+ 范围摘要。 */
    private record ScopePick(List<Sku> skus, String scopeRef) {
    }

    /**
     * 按范围挑 SKU。
     *
     * <p>全量与按分类只取<b>启用</b> SKU（停用品不进日常盘点范围）；
     * 手工选是「人明确点名」，停用的也允许盘（仓库里可能还有实物）。
     */
    private ScopePick pickSkus(int scope, Long categoryId, List<Long> skuIds) {
        if (scope == Stocktake.SCOPE_ALL) {
            List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                    .eq(Sku::getStatus, 1)
                    .orderByAsc(Sku::getSpuId)
                    .orderByAsc(Sku::getId));
            return new ScopePick(skus, "全部启用 SKU");
        }
        if (scope == Stocktake.SCOPE_CATEGORY) {
            List<Long> categoryIds = categoryService.subtreeIds(categoryId);
            List<Long> spuIds = spuMapper.selectList(new LambdaQueryWrapper<Spu>()
                            .select(Spu::getId)
                            .in(Spu::getCategoryId, categoryIds))
                    .stream().map(Spu::getId).toList();
            if (spuIds.isEmpty()) {
                return new ScopePick(List.of(), "分类 #" + categoryId + "（" + categoryIds.size() + " 个分类）");
            }
            List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                    .in(Sku::getSpuId, spuIds)
                    .eq(Sku::getStatus, 1)
                    .orderByAsc(Sku::getSpuId)
                    .orderByAsc(Sku::getId));
            return new ScopePick(skus, "分类 #" + categoryId + "（" + categoryIds.size() + " 个分类）");
        }
        if (skuIds == null || skuIds.isEmpty()) {
            throw new BizException("请选择至少一个 SKU");
        }
        Set<Long> distinct = new LinkedHashSet<>();
        for (Long skuId : skuIds) {
            if (skuId == null) {
                throw new BizException("请选择至少一个 SKU");
            }
            distinct.add(skuId);
        }
        if (distinct.size() > MAX_SKU_PICK) {
            throw new BizException("一次最多选择 " + MAX_SKU_PICK + " 个 SKU");
        }
        Map<Long, Sku> found = skuMapper.selectBatchIds(distinct).stream()
                .collect(Collectors.toMap(Sku::getId, sku -> sku));
        List<Sku> ordered = new ArrayList<>(distinct.size());
        for (Long skuId : distinct) {
            Sku sku = found.get(skuId);
            if (sku == null) {
                throw new BizException("SKU 不存在：" + skuId);
            }
            ordered.add(sku);
        }
        return new ScopePick(ordered, "手工选 " + ordered.size() + " 个 SKU");
    }

    /** 一页单据的差异汇总（一次 IN 查询）。 */
    private Map<Long, StocktakeCounts> summarize(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return itemMapper.summarize(ids).stream()
                .collect(Collectors.toMap(StocktakeCounts::stocktakeId, counts -> counts));
    }

    private StocktakeViews.ListRow toListRow(Stocktake entity, StocktakeCounts counts) {
        int counted = counts == null || counts.countedCount() == null ? 0 : counts.countedCount();
        int diff = counts == null || counts.diffCount() == null ? 0 : counts.diffCount();
        int gain = counts == null || counts.gainQty() == null ? 0 : counts.gainQty();
        int loss = counts == null || counts.lossQty() == null ? 0 : counts.lossQty();
        return new StocktakeViews.ListRow(entity.getId(), entity.getStocktakeNo(), entity.getName(),
                entity.getScope(), StocktakeViews.scopeLabelOf(entity.getScope()), entity.getScopeRef(),
                entity.getStatus(), StocktakeViews.labelOf(entity.getStatus()),
                entity.getItemCount(), counted, diff, gain, loss,
                entity.getCreatedBy(), entity.getStartedAt(), entity.getSubmittedAt(),
                entity.getFinishedAt(), entity.getCanceledAt(), entity.getRemark());
    }

    /** 明细内存汇总：{已盘行数, 差异行数, 盘盈件数, 盘亏件数}。 */
    private static int[] sumsOf(List<StocktakeItem> items) {
        int counted = 0;
        int diffRows = 0;
        int gain = 0;
        int loss = 0;
        for (StocktakeItem item : items) {
            if (item.getCountedQty() == null) {
                continue;
            }
            counted++;
            int diff = diffOf(item);
            if (diff == 0) {
                continue;
            }
            diffRows++;
            if (diff > 0) {
                gain += diff;
            } else {
                loss -= diff;
            }
        }
        return new int[] {counted, diffRows, gain, loss};
    }

    /** 差异 = 实盘 − 账面；未盘按 0 差（不会进调整）。 */
    private static int diffOf(StocktakeItem item) {
        if (item.getCountedQty() == null) {
            return 0;
        }
        return item.getCountedQty() - nz(item.getBookQty());
    }

    /** 盘亏预检：一次把「盘亏后库存不足」的 SKU 都列出来，避免逐行抛第一条就中断。 */
    private void requireEnoughStock(List<StocktakeItem> items) {
        List<StocktakeItem> losing = items.stream().filter(item -> diffOf(item) < 0).toList();
        if (losing.isEmpty()) {
            return;
        }
        Map<Long, Integer> stockById = currentStockOf(losing);
        List<String> lacks = new ArrayList<>();
        for (StocktakeItem item : losing) {
            int current = stockById.getOrDefault(item.getSkuId(), 0);
            if (current + diffOf(item) < 0) {
                lacks.add(nameOf(item) + " 当前 " + current + " 件，盘亏 " + (-diffOf(item)) + " 件");
            }
        }
        if (lacks.isEmpty()) {
            return;
        }
        String joined = String.join("；", lacks.subList(0, Math.min(lacks.size(), MAX_LACK_HINTS)));
        String suffix = lacks.size() > MAX_LACK_HINTS ? "（共 " + lacks.size() + " 个 SKU）" : "";
        throw new BizException("盘亏后可用库存不足：" + joined + suffix);
    }

    private Map<Long, Integer> currentStockOf(Collection<StocktakeItem> items) {
        List<Long> skuIds = items.stream().map(StocktakeItem::getSkuId)
                .filter(Objects::nonNull).distinct().toList();
        if (skuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> stock = new HashMap<>();
        for (Sku sku : skuMapper.selectBatchIds(skuIds)) {
            stock.put(sku.getId(), nz(sku.getStock()));
        }
        return stock;
    }

    private Map<Long, String> spuNamesOf(List<Sku> skus) {
        List<Long> spuIds = skus.stream().map(Sku::getSpuId).filter(Objects::nonNull).distinct().toList();
        if (spuIds.isEmpty()) {
            return Map.of();
        }
        return spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, spu -> nz(spu.getName())));
    }

    /** 明细按 id 升序；包内可见供 {@link StocktakeGapService} 复用（不复制第二份取明细逻辑）。 */
    List<StocktakeItem> itemsOf(Long stocktakeId) {
        return itemMapper.selectList(new LambdaQueryWrapper<StocktakeItem>()
                .eq(StocktakeItem::getStocktakeId, stocktakeId)
                .orderByAsc(StocktakeItem::getId));
    }

    private long countByStatus(int status) {
        return stocktakeMapper.selectCount(new LambdaQueryWrapper<Stocktake>()
                .eq(Stocktake::getStatus, status));
    }

    /** 取单，不存在报「盘点单不存在」；包内可见供 {@link StocktakeGapService} 复用。 */
    Stocktake require(Long id) {
        Stocktake entity = id == null ? null : stocktakeMapper.selectById(id);
        if (entity == null) {
            throw new BizException("盘点单不存在：" + id);
        }
        return entity;
    }

    /** 盘点单号：{@code PC + yyyyMMdd + 6 位当日序号}；撞号顺延（同 M56/M59 做法）。 */
    private String nextNo() {
        String prefix = "PC" + LocalDate.now().format(DAY);
        long seq = stocktakeMapper.selectCount(new LambdaQueryWrapper<Stocktake>()
                .likeRight(Stocktake::getStocktakeNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            long used = stocktakeMapper.selectCount(new LambdaQueryWrapper<Stocktake>()
                    .eq(Stocktake::getStocktakeNo, candidate));
            if (used == 0) {
                return candidate;
            }
        }
        throw new BizException("盘点单号生成失败，请重试");
    }

    private static String requireName(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new BizException("盘点名称必填，2~64 字");
        }
        if (trimmed.length() < MIN_NAME || trimmed.length() > MAX_NAME) {
            throw new BizException("盘点名称必填，2~64 字");
        }
        return trimmed;
    }

    private static String nameOf(StocktakeItem item) {
        String no = item.getSkuNo();
        return "「" + (no == null || no.isBlank() ? nz(item.getSkuName()) : no) + "」";
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    private static long nzLong(Long value) {
        return value == null ? 0L : value;
    }

    private static byte[] withBom(String text) {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] bom = CsvCodec.BOM.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return out;
    }
}
