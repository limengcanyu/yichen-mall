package com.yichen.mall.inventory.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.inventory.dto.InventoryTurnoverViews;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.trade.dto.InventoryTurnoverRows;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 库存周转与呆滞分析（M66）：区间汇总 / SKU 排行 / 单 SKU 逐月销量。
 *
 * <p><b>纯读、零建表零加列零索引、无缓存</b>——所有数字从 {@code pms_sku}（库存与成本价）与
 * {@code oms_order(_item)}（销量）现算。加缓存会让「刚卖出一单不出现在周转里」，同 M63/M64/M65 的结论。
 *
 * <p>三条硬口径（改必须三处同改，第 42 套 e2e 交叉断言兜底）：
 * <ol>
 *   <li>销量 = 支付时间落 {@code [start, end)} 的明细件数，<b>退款 / 取消 / 超时都不回退</b>
 *       （同 {@code pms_spu.sold_count}，因此不能与 M26 看板含退款的 GMV 互相校验）；</li>
 *   <li>库存金额 = <b>可用库存</b> {@code stock × costPrice}，锁定件只展示不计价；缺价即
 *       {@code null}、任一行缺价则汇总 {@code null}（空 ≠ 0，M61 结论）；</li>
 *   <li>只统计在售 SKU（{@code status = 1}）：下架 SKU 的货还在仓里但不参与周转。</li>
 * </ol>
 */
@Service
public class InventoryTurnoverService {

    /** 只认 30 / 90 / 180 天，其它值回落 90（同 M26 的「非法回落不报错」范式）。 */
    static final int DEFAULT_DAYS = 90;

    static final List<Integer> DAYS = List.of(30, 90, 180);

    static final int DEFAULT_LIMIT = 20;

    static final int MAX_LIMIT = 50;

    static final int DEFAULT_MONTHS = 6;

    static final List<Integer> MONTHS = List.of(3, 6, 12);

    static final String STATE_ALL = "all";

    /** 状态码 → 文案；顺序即 {@link InventoryTurnoverViews.Summary#states()} 的输出顺序。 */
    static final Map<String, String> STATE_LABELS = stateLabels();

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final OrderItemMapper orderItemMapper;
    private final int slowDays;
    private final int deadDays;

    public InventoryTurnoverService(SkuMapper skuMapper,
                                    SpuMapper spuMapper,
                                    OrderItemMapper orderItemMapper,
                                    @Value("${yichen.mall.inventory.slow-days:60}") int slowDays,
                                    @Value("${yichen.mall.inventory.dead-days:180}") int deadDays) {
        this.skuMapper = skuMapper;
        this.spuMapper = spuMapper;
        this.orderItemMapper = orderItemMapper;
        this.slowDays = slowDays > 0 ? slowDays : 60;
        this.deadDays = deadDays > 0 ? deadDays : 180;
    }

    /** 区间汇总：{@code states} 五桶互斥完备，合计必等于 {@code skuCount}。 */
    public InventoryTurnoverViews.Summary summary(String daysParam) {
        Snapshot snapshot = snapshot(normalizeDays(daysParam));
        List<InventoryTurnoverViews.SkuRow> rows = snapshot.rows();
        long stockQty = 0L;
        long lockedQty = 0L;
        long soldQty = 0L;
        int missingCost = 0;
        BigDecimal amount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        Map<String, long[]> byState = new HashMap<>();
        Map<String, BigDecimal> amountByState = new HashMap<>();
        Set<String> stateMissing = new HashSet<>();
        for (InventoryTurnoverViews.SkuRow row : rows) {
            stockQty += row.stock();
            lockedQty += row.lockedStock();
            soldQty += row.soldQty();
            long[] slot = byState.computeIfAbsent(row.state(), key -> new long[2]);
            slot[0] += 1;
            slot[1] += row.stock();
            if (row.stock() > 0 && row.costPrice() == null) {
                missingCost++;
                stateMissing.add(row.state());
            }
            if (row.stockAmount() != null) {
                amount = amount.add(row.stockAmount());
                amountByState.merge(row.state(), row.stockAmount(), BigDecimal::add);
            }
        }
        List<InventoryTurnoverViews.StateBucket> states = new ArrayList<>();
        for (Map.Entry<String, String> entry : STATE_LABELS.entrySet()) {
            long[] slot = byState.getOrDefault(entry.getKey(), new long[2]);
            states.add(new InventoryTurnoverViews.StateBucket(entry.getKey(), entry.getValue(),
                    (int) slot[0], slot[1],
                    // 空桶不声称「0 元」：没有行就没有金额，与「有行但缺价 → null」区分开
                    slot[0] == 0 || stateMissing.contains(entry.getKey()) ? null
                            : amountByState.getOrDefault(entry.getKey(),
                                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))));
        }
        return new InventoryTurnoverViews.Summary(
                snapshot.days(),
                label(snapshot.days()),
                snapshot.from().toLocalDate().toString(),
                snapshot.to().toLocalDate().toString(),
                rows.size(),
                stockQty,
                lockedQty,
                missingCost > 0 ? null : amount,
                missingCost,
                soldQty,
                turnoverOf(stockQty, soldQty, snapshot.days()),
                (int) byState.getOrDefault("SLOW", new long[2])[0],
                (int) byState.getOrDefault("DEAD", new long[2])[0],
                (int) byState.getOrDefault("ZERO", new long[2])[0],
                states);
    }

    /** SKU 排行：{@code state} 未知回落 slow、{@code limit} 越界回落 20，排序与分页只在内存做（不写第二套 SQL）。 */
    public InventoryTurnoverViews.RankingView skus(String daysParam, String state, String limitParam) {
        Snapshot snapshot = snapshot(normalizeDays(daysParam));
        String normalized = normalizeState(state);
        int limit = normalizeLimit(limitParam);
        List<InventoryTurnoverViews.SkuRow> items = new ArrayList<>();
        for (InventoryTurnoverViews.SkuRow row : snapshot.rows()) {
            if (STATE_ALL.equals(normalized) || normalized.equalsIgnoreCase(row.state())) {
                items.add(row);
            }
        }
        items.sort(RANKING);
        if (items.size() > limit) {
            items = new ArrayList<>(items.subList(0, limit));
        }
        return new InventoryTurnoverViews.RankingView(snapshot.days(), normalized, limit, items);
    }

    /**
     * 单 SKU 逐月销量：点集恒为 {@code months} 个（空月补 0），SKU 不存在时名称与状态为 null。
     *
     * <p>周转天数与状态**必须用与排行同一个 {@code days} 窗口**算：如果这里改用「近 months 个月」
     * 折算，同一个 SKU 在页面行上显示慢销、点开抽屉变成呆滞，两套口径立刻打架（M66-2 首轮截图
     * 就是这么发现的）。所以窗口销量取自 {@link OrderItemMapper#soldQtyBySku} 的全量聚合。
     */
    public InventoryTurnoverViews.HistoryView skuHistory(String skuIdParam, String monthsParam,
                                                         String daysParam) {
        int months = normalizeMonths(monthsParam);
        int days = normalizeDays(daysParam);
        LocalDate today = LocalDate.now();
        LocalDate firstOfThisMonth = today.withDayOfMonth(1);
        LocalDate firstMonth = firstOfThisMonth.minusMonths(months - 1L);
        LocalDateTime from = firstMonth.atStartOfDay();
        LocalDateTime to = firstOfThisMonth.plusMonths(1).atStartOfDay();
        Long skuId = parseLong(skuIdParam);
        Map<String, Long> byMonth = new HashMap<>();
        String skuNo = null;
        String skuName = null;
        String spuName = null;
        int stock = 0;
        BigDecimal turnoverDays = null;
        String state = null;
        if (skuId != null) {
            for (InventoryTurnoverRows.MonthSold sold : orderItemMapper.soldQtyByMonth(skuId, from, to)) {
                if (sold.month() != null) {
                    byMonth.merge(sold.month(), nullToZero(sold.soldQty()), Long::sum);
                }
            }
            Sku sku = skuMapper.selectById(skuId);
            if (sku != null) {
                skuNo = sku.getSkuNo();
                skuName = sku.getName();
                stock = nullToZero(sku.getStock());
                Spu spu = sku.getSpuId() == null ? null : spuMapper.selectById(sku.getSpuId());
                spuName = spu == null ? null : spu.getName();
                LocalDateTime windowTo = today.plusDays(1).atStartOfDay();
                long soldInWindow = 0L;
                for (InventoryTurnoverRows.SkuSold sold
                        : orderItemMapper.soldQtyBySku(windowTo.minusDays(days), windowTo)) {
                    if (skuId.equals(sold.skuId())) {
                        soldInWindow = nullToZero(sold.soldQty());
                        break;
                    }
                }
                turnoverDays = turnoverOf(stock, soldInWindow, days);
                state = stateOf(stock, soldInWindow, turnoverDays);
            }
        }
        List<InventoryTurnoverViews.HistoryPoint> points = new ArrayList<>();
        for (int i = 0; i < months; i++) {
            String month = firstMonth.plusMonths(i).format(MONTH);
            points.add(new InventoryTurnoverViews.HistoryPoint(month, labelOf(month),
                    byMonth.getOrDefault(month, 0L)));
        }
        return new InventoryTurnoverViews.HistoryView(skuId, skuNo, skuName, spuName, months, days,
                stock, turnoverDays, state, state == null ? null : STATE_LABELS.get(state), points);
    }

    /** 一次把「在售 SKU + 商品名 + 区间销量」拉全并逐行算指标，汇总与排行共用（不写第二套查询）。 */
    private Snapshot snapshot(int days) {
        LocalDate today = LocalDate.now();
        LocalDateTime to = today.plusDays(1).atStartOfDay();
        LocalDateTime from = to.minusDays(days);
        List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>()
                .eq(Sku::getStatus, 1)
                .orderByAsc(Sku::getId));
        Map<Long, Long> soldBySku = new HashMap<>();
        for (InventoryTurnoverRows.SkuSold sold : orderItemMapper.soldQtyBySku(from, to)) {
            if (sold.skuId() != null) {
                soldBySku.merge(sold.skuId(), nullToZero(sold.soldQty()), Long::sum);
            }
        }
        Map<Long, String> spuNames = new HashMap<>();
        Set<Long> spuIds = new HashSet<>();
        for (Sku sku : skus) {
            if (sku.getSpuId() != null) {
                spuIds.add(sku.getSpuId());
            }
        }
        if (!spuIds.isEmpty()) {
            for (Spu spu : spuMapper.selectList(new LambdaQueryWrapper<Spu>().in(Spu::getId, spuIds))) {
                spuNames.put(spu.getId(), spu.getName());
            }
        }
        List<InventoryTurnoverViews.SkuRow> rows = new ArrayList<>();
        for (Sku sku : skus) {
            int stock = nullToZero(sku.getStock());
            long soldQty = soldBySku.getOrDefault(sku.getId(), 0L);
            BigDecimal turnoverDays = turnoverOf(stock, soldQty, days);
            String state = stateOf(stock, soldQty, turnoverDays);
            rows.add(new InventoryTurnoverViews.SkuRow(
                    sku.getId(),
                    sku.getSkuNo(),
                    sku.getName(),
                    sku.getSpuId() == null ? null : spuNames.getOrDefault(sku.getSpuId(), ""),
                    stock,
                    nullToZero(sku.getLockedStock()),
                    sku.getCostPrice(),
                    amountOf(stock, sku.getCostPrice()),
                    soldQty,
                    dailyAvgOf(soldQty, days),
                    turnoverDays,
                    state,
                    STATE_LABELS.get(state)));
        }
        return new Snapshot(days, from, to, rows);
    }

    /**
     * 状态判定唯一实现（顺序短路）：无库存 → 零动销 → 周转超 {@code deadDays} 呆滞 → 超
     * {@code slowDays} 慢销 → 正常。
     */
    String stateOf(int stock, long soldQty, BigDecimal turnoverDays) {
        if (stock <= 0) {
            return "EMPTY";
        }
        if (soldQty <= 0 || turnoverDays == null) {
            return "ZERO";
        }
        if (turnoverDays.compareTo(BigDecimal.valueOf(deadDays)) > 0) {
            return "DEAD";
        }
        if (turnoverDays.compareTo(BigDecimal.valueOf(slowDays)) > 0) {
            return "SLOW";
        }
        return "NORMAL";
    }

    /** 周转天数 = 库存 / 日均销量（1 位小数）；无销量或库存为 0 时为 null。 */
    static BigDecimal turnoverOf(long stock, long soldQty, long days) {
        if (soldQty <= 0 || stock <= 0 || days <= 0) {
            return null;
        }
        BigDecimal avg = BigDecimal.valueOf(soldQty)
                .divide(BigDecimal.valueOf(days), 6, RoundingMode.HALF_UP);
        return BigDecimal.valueOf(stock).divide(avg, 1, RoundingMode.HALF_UP);
    }

    /** 日均销量（4 位小数）；{@code days <= 0} 时为 0。 */
    static BigDecimal dailyAvgOf(long soldQty, long days) {
        if (days <= 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(soldQty).divide(BigDecimal.valueOf(days), 4, RoundingMode.HALF_UP);
    }

    /** 库存金额：库存为 0 恒为 0（没压钱）；否则缺价 {@code null}，有价 {@code stock × cost} 2 位。 */
    static BigDecimal amountOf(int stock, BigDecimal costPrice) {
        if (stock <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (costPrice == null) {
            return null;
        }
        return costPrice.multiply(BigDecimal.valueOf(stock)).setScale(2, RoundingMode.HALF_UP);
    }

    static int normalizeDays(String value) {
        Long parsed = parseLong(value);
        if (parsed == null || !DAYS.contains(parsed.intValue())) {
            return DEFAULT_DAYS;
        }
        return parsed.intValue();
    }

    static int normalizeLimit(String value) {
        Long parsed = parseLong(value);
        if (parsed == null || parsed < 1 || parsed > MAX_LIMIT) {
            return DEFAULT_LIMIT;
        }
        return parsed.intValue();
    }

    static int normalizeMonths(String value) {
        Long parsed = parseLong(value);
        if (parsed == null || !MONTHS.contains(parsed.intValue())) {
            return DEFAULT_MONTHS;
        }
        return parsed.intValue();
    }

    static String normalizeState(String value) {
        if (value == null) {
            return "slow";
        }
        String lower = value.trim().toLowerCase();
        return switch (lower) {
            case "dead", "zero", STATE_ALL -> lower;
            default -> "slow";
        };
    }

    static String label(int days) {
        return "近 " + days + " 天";
    }

    private static String labelOf(String month) {
        int dash = month.indexOf('-');
        String tail = dash < 0 ? month : month.substring(dash + 1);
        return Integer.parseInt(tail) + "月";
    }

    private static Map<String, String> stateLabels() {
        Map<String, String> labels = new java.util.LinkedHashMap<>();
        labels.put("NORMAL", "正常");
        labels.put("SLOW", "慢销");
        labels.put("DEAD", "呆滞");
        labels.put("ZERO", "零动销");
        labels.put("EMPTY", "无库存");
        return java.util.Collections.unmodifiableMap(labels);
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static long nullToZero(Long value) {
        return value == null ? 0L : value;
    }

    private static int nullToZero(Integer value) {
        return value == null ? 0 : value;
    }

    /** 库存金额降序（缺价最后）→ 库存件数降序 → SKU ID 升序。 */
    private static final Comparator<InventoryTurnoverViews.SkuRow> RANKING =
            Comparator.comparing((InventoryTurnoverViews.SkuRow row) -> row.stockAmount() == null)
                    .thenComparing(row -> row.stockAmount() == null ? BigDecimal.ZERO : row.stockAmount(),
                            Comparator.reverseOrder())
                    .thenComparing(InventoryTurnoverViews.SkuRow::stock, Comparator.reverseOrder())
                    .thenComparing(InventoryTurnoverViews.SkuRow::skuId);

    /** 一次快照：区间 + 逐 SKU 行，汇总与排行共用。 */
    private record Snapshot(int days, LocalDateTime from, LocalDateTime to,
                            List<InventoryTurnoverViews.SkuRow> rows) {
    }
}
