package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.SupplierEvalRows;
import com.yichen.mall.replenish.dto.SupplierEvalViews;
import com.yichen.mall.replenish.dto.SupplierReconcileViews;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import com.yichen.mall.replenish.mapper.SupplierEvalQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierReconcileQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierReconcileRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 供应商交付绩效（M69，纯读）：按供应商给出准时率、交付周期分位、拒收率与入库金额。
 *
 * <p>五条硬口径：
 * <ol>
 *   <li><b>时间锚点 = 首到货时间</b>：窗口 {@code first_arrived_at ∈ [from, to+1)}，
 *       首到货取该单<b>全量</b> {@code MIN(created_at)}（不受窗口截断，否则上月末到货的单会被判成本月首到货）；</li>
 *   <li><b>准时 = 首到货日 &lt;= 承诺到货日</b>（当天算准时），只统计填了交期的单，
 *       并下发 {@code coverRate} 让页面明示「有多少单真约定了交期」；</li>
 *   <li><b>件数与金额复用 M60 的窗口聚合</b>（{@code SupplierReconcileQueryMapper.summarize}），
 *       绩效页与对账页的数字必然相等，不在这里写第二条件数 SQL；</li>
 *   <li><b>在途单是当前状态</b>（已下单且无任何到货），不属区间统计、不进准时率分母；</li>
 *   <li><b>纯读</b>：不写任何业务表，{@code expected_date} 的录入侵在 M69-1 的建单/下单接口里。</li>
 * </ol>
 *
 * <p>{@code supplierId} 约定同 M60：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤。
 */
@Service
public class SupplierEvalService {

    /** 支持的区间档位（采购复盘按季度/半年），非法值回落 90。 */
    static final List<Integer> DAYS = List.of(30, 90, 180);

    static final int DEFAULT_DAYS = 90;

    /** 详情页单据清单上限（再多请缩小区间）。 */
    static final int MAX_DETAIL_ORDERS = 50;

    static final int DEFAULT_LATE_LIMIT = 10;

    static final int MAX_LATE_LIMIT = 20;

    /** 「关注」阈值：拒收率超过它、且到货件数不少于 {@link #WATCH_MIN_ARRIVED}，才算值得谈的问题。 */
    static final BigDecimal WATCH_REJECT_PERCENT = new BigDecimal("5.00");

    static final int WATCH_MIN_ARRIVED = 100;

    /** 「未指定供应商」的过滤值（0 不是合法自增 id，同 M60）。 */
    static final long UNSPECIFIED_ID = 0L;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 排序：未指定最后 → 超期单 desc → 拒收率 desc（null 最后） → 入库金额 desc（null 最后） → id asc。 */
    private static final Comparator<SupplierEvalViews.SupplierRow> ROW_ORDER =
            Comparator.comparing((SupplierEvalViews.SupplierRow r) -> r.supplierId() == null)
                    .thenComparing(r -> r.metrics().lateOrders(), Comparator.reverseOrder())
                    .thenComparing(r -> r.metrics().rejectRate(), Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(r -> r.metrics().receivedAmount(), Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(r -> r.supplierId() == null ? Long.MAX_VALUE : r.supplierId());

    private final SupplierEvalQueryMapper evalMapper;
    private final SupplierReconcileQueryMapper reconcileMapper;

    public SupplierEvalService(SupplierEvalQueryMapper evalMapper, SupplierReconcileQueryMapper reconcileMapper) {
        this.evalMapper = evalMapper;
        this.reconcileMapper = reconcileMapper;
    }

    /** 排行榜 + 合计。 */
    public SupplierEvalViews.Summary summary(Integer days, Long supplierId) {
        int span = normalizeDays(days);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);
        assertSupplierExists(supplierId);

        List<SupplierEvalRows.EvalOrderRow> orders = evalMapper.selectDeliveredOrders(startOf(from), endOf(to), supplierId);
        List<SupplierReconcileRow> quantities = reconcileMapper.summarize(startOf(from), endOf(to), supplierId, null);
        List<SupplierEvalRows.PendingRow> pendings = evalMapper.selectPendingBySupplier(supplierId);
        Map<Long, String> codes = supplierCodes();

        Map<Long, List<SupplierEvalRows.EvalOrderRow>> ordersBy = groupOrders(orders);
        Map<Long, Quantities> qtyBy = groupQuantities(quantities);
        Map<Long, Integer> pendingBy = groupPending(pendings);
        Map<Long, String> names = groupNames(orders, quantities, pendings);

        Set<Long> keys = new LinkedHashSet<>();
        keys.addAll(ordersBy.keySet());
        keys.addAll(qtyBy.keySet());
        keys.addAll(pendingBy.keySet());

        List<SupplierEvalViews.SupplierRow> rows = new ArrayList<>(keys.size());
        for (Long key : keys) {
            SupplierEvalViews.Metrics metrics = metricsOf(
                    ordersBy.getOrDefault(key, List.of()),
                    qtyBy.getOrDefault(key, Quantities.EMPTY),
                    pendingBy.getOrDefault(key, 0));
            rows.add(new SupplierEvalViews.SupplierRow(key, codeOf(codes, key),
                    SupplierReconcileViews.nameOf(key, names.get(key)), metrics, watchOf(metrics)));
        }
        rows.sort(ROW_ORDER);

        SupplierEvalViews.Metrics totals = metricsOf(orders, sumOf(qtyBy.values()),
                pendingBy.values().stream().mapToInt(Integer::intValue).sum());
        return new SupplierEvalViews.Summary(span, label(span), from, to, totals, rows);
    }

    /** 单供应商详情：指标 + 分月序列 + 单据清单（最多 50 条）。 */
    public SupplierEvalViews.Detail detail(Long supplierId, Integer days) {
        int span = normalizeDays(days);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);
        // 0 是「未指定供应商」的过滤值（同 M60），归一成 null 才能命中空供应商的单
        Long target = supplierId != null && supplierId == UNSPECIFIED_ID ? null : supplierId;
        assertSupplierExists(target);

        List<SupplierEvalRows.EvalOrderRow> orders = evalMapper.selectDeliveredOrders(startOf(from), endOf(to), target);
        List<SupplierReconcileRow> quantities = reconcileMapper.summarize(startOf(from), endOf(to), target, null);
        List<SupplierEvalRows.PendingRow> pendings = evalMapper.selectPendingBySupplier(target);
        List<SupplierEvalRows.MonthQtyRow> monthly =
                evalMapper.selectMonthlyQuantities(startOf(from), endOf(to), target);

        Quantities qty = quantities.isEmpty() ? Quantities.EMPTY : quantityOf(quantities.get(0));
        int pending = pendings.isEmpty() ? 0 : nz(pendings.get(0).pendingCount());
        SupplierEvalViews.Metrics metrics = metricsOf(orders, qty, pending);

        String name = supplierNameOf(orders, quantities, pendings);
        String code = codeOf(supplierCodes(), target);

        boolean truncated = orders.size() > MAX_DETAIL_ORDERS;
        List<SupplierEvalRows.EvalOrderRow> head = truncated ? orders.subList(0, MAX_DETAIL_ORDERS) : orders;
        List<SupplierEvalViews.DetailOrder> detailOrders = new ArrayList<>(head.size());
        for (SupplierEvalRows.EvalOrderRow row : head) {
            detailOrders.add(new SupplierEvalViews.DetailOrder(row.replenishNo(), row.orderedAt(),
                    row.expectedDate(), row.firstArrivedAt(), lateDaysOf(row),
                    nz(row.arrivedQty()), nz(row.rejectedQty()), row.receivedAmount()));
        }
        return new SupplierEvalViews.Detail(target, code,
                SupplierReconcileViews.nameOf(target, name), span, label(span), metrics,
                monthsOf(orders, monthly), detailOrders, truncated);
    }

    /** 超期最严重的单（跨供应商）。 */
    public SupplierEvalViews.Late late(Integer days, Integer limit) {
        int span = normalizeDays(days);
        int size = normalizeLimit(limit);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);

        List<SupplierEvalRows.EvalOrderRow> orders = evalMapper.selectDeliveredOrders(startOf(from), endOf(to), null);
        List<SupplierEvalViews.LateItem> items = new ArrayList<>();
        for (SupplierEvalRows.EvalOrderRow row : orders) {
            int late = lateDaysOf(row);
            if (late > 0) {
                items.add(new SupplierEvalViews.LateItem(row.replenishNo(), row.supplierId(),
                        SupplierReconcileViews.nameOf(row.supplierId(), row.supplierName()),
                        row.expectedDate(), row.firstArrivedAt(), late));
            }
        }
        items.sort(Comparator.comparing(SupplierEvalViews.LateItem::lateDays, Comparator.reverseOrder())
                .thenComparing(SupplierEvalViews.LateItem::replenishNo));
        return new SupplierEvalViews.Late(span, label(span),
                items.size() > size ? new ArrayList<>(items.subList(0, size)) : items);
    }

    // ---------- 指标 ----------

    /**
     * 一套指标：及时性来自逐单（{@code orders}），件数金额来自 M60 的聚合（{@code qty}），在途来自当前状态。
     *
     * <p>比率全部是<b>百分数</b>（{@code 66.67} = 66.67%），分母为 0 时给 {@code null}。
     */
    SupplierEvalViews.Metrics metricsOf(List<SupplierEvalRows.EvalOrderRow> orders, Quantities qty, int pending) {
        int delivered = orders.size();
        int withDue = 0;
        int onTime = 0;
        int lateSum = 0;
        int lateMax = 0;
        List<Integer> cycles = new ArrayList<>(delivered);
        for (SupplierEvalRows.EvalOrderRow row : orders) {
            int late = lateDaysOf(row);
            if (row.expectedDate() != null) {
                withDue++;
                if (late == 0) {
                    onTime++;
                } else {
                    lateSum += late;
                    lateMax = Math.max(lateMax, late);
                }
            }
            if (row.orderedAt() != null && row.firstArrivedAt() != null) {
                cycles.add((int) ChronoUnit.DAYS.between(row.orderedAt().toLocalDate(),
                        row.firstArrivedAt().toLocalDate()));
            }
        }
        int lateOrders = withDue - onTime;
        cycles.sort(Integer::compareTo);

        return new SupplierEvalViews.Metrics(
                delivered, pending, withDue, onTime,
                percentOf(onTime, withDue), percentOf(withDue, delivered),
                lateOrders,
                lateOrders == 0 ? null : BigDecimal.valueOf(lateSum)
                        .divide(BigDecimal.valueOf(lateOrders), 2, RoundingMode.HALF_UP),
                lateOrders == 0 ? null : lateMax,
                percentile(cycles, 50), percentile(cycles, 90),
                qty.arrived(), qty.received(), qty.rejected(), qty.returned(),
                Math.max(qty.rejected() - qty.returned(), 0),
                percentOf(qty.rejected(), qty.arrived()),
                percentOf(qty.received(), qty.arrived()),
                percentOf(qty.returned(), qty.rejected()),
                qty.receivedAmount(), qty.missingCost());
    }

    /**
     * 超期天数：未约定交期返回 0（不参与准时判定），按时或提前也返回 0。
     *
     * <p>「当天到货算准时」——{@code firstArrived.toLocalDate() <= expectedDate}。
     */
    static int lateDaysOf(SupplierEvalRows.EvalOrderRow row) {
        if (row.expectedDate() == null || row.firstArrivedAt() == null) {
            return 0;
        }
        long late = ChronoUnit.DAYS.between(row.expectedDate(), row.firstArrivedAt().toLocalDate());
        return late <= 0 ? 0 : (int) late;
    }

    /** nearest-rank 分位：第 {@code ceil(p% × n)} 小的值（1 基），空集返回 null。 */
    static Integer percentile(List<Integer> sorted, int percent) {
        if (sorted == null || sorted.isEmpty()) {
            return null;
        }
        int rank = (int) Math.ceil(percent / 100.0 * sorted.size());
        int index = Math.min(Math.max(rank - 1, 0), sorted.size() - 1);
        return sorted.get(index);
    }

    /** 百分数（scale 2）；分母为 0 返回 null——「没有样本」不是「0%」。 */
    static BigDecimal percentOf(long part, long total) {
        if (total <= 0) {
            return null;
        }
        return BigDecimal.valueOf(part).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    /**
     * 关注标记：有超期单，或者「拒收率 &gt; 5% 且到货 ≥ 100 件」。
     *
     * <p>小样本不构成结论（3 件里退 1 件 = 33% 不该被标红），所以门槛写死常量、不做配置
     * （配置化会滑向评分模型，属不做项）。
     */
    static boolean watchOf(SupplierEvalViews.Metrics metrics) {
        if (nz(metrics.lateOrders()) > 0) {
            return true;
        }
        return metrics.rejectRate() != null
                && metrics.rejectRate().compareTo(WATCH_REJECT_PERCENT) > 0
                && nz(metrics.arrivedQty()) >= WATCH_MIN_ARRIVED;
    }

    /** 分月：单据维度按首到货归月，件数金额取与对账同源的月度聚合。 */
    List<SupplierEvalViews.MonthRow> monthsOf(List<SupplierEvalRows.EvalOrderRow> orders,
                                              List<SupplierEvalRows.MonthQtyRow> monthly) {
        Map<String, int[]> byMonth = new LinkedHashMap<>();
        for (SupplierEvalRows.EvalOrderRow row : orders) {
            String month = row.firstArrivedAt().toLocalDate().toString().substring(0, 7);
            int[] acc = byMonth.computeIfAbsent(month, key -> new int[3]);
            acc[0]++;
            if (row.expectedDate() != null) {
                if (lateDaysOf(row) == 0) {
                    acc[1]++;
                } else {
                    acc[2]++;
                }
            }
        }
        Map<String, SupplierEvalRows.MonthQtyRow> qtyByMonth = new HashMap<>();
        for (SupplierEvalRows.MonthQtyRow row : monthly) {
            qtyByMonth.put(row.month(), row);
        }
        Set<String> months = new LinkedHashSet<>(byMonth.keySet());
        months.addAll(qtyByMonth.keySet());
        List<String> ordered = new ArrayList<>(months);
        ordered.sort(String::compareTo);

        List<SupplierEvalViews.MonthRow> result = new ArrayList<>(ordered.size());
        for (String month : ordered) {
            int[] acc = byMonth.getOrDefault(month, new int[3]);
            SupplierEvalRows.MonthQtyRow qty = qtyByMonth.get(month);
            int arrived = qty == null ? 0 : nz(qty.arrivedQty());
            int rejected = qty == null ? 0 : nz(qty.rejectedQty());
            result.add(new SupplierEvalViews.MonthRow(month, acc[0], acc[1], acc[2],
                    percentOf(rejected, arrived), qty == null ? null : qty.receivedAmount()));
        }
        return result;
    }

    // ---------- 装配 ----------

    private Map<Long, List<SupplierEvalRows.EvalOrderRow>> groupOrders(List<SupplierEvalRows.EvalOrderRow> orders) {
        Map<Long, List<SupplierEvalRows.EvalOrderRow>> map = new HashMap<>();
        for (SupplierEvalRows.EvalOrderRow row : orders) {
            map.computeIfAbsent(row.supplierId(), key -> new ArrayList<>()).add(row);
        }
        return map;
    }

    private Map<Long, Quantities> groupQuantities(List<SupplierReconcileRow> rows) {
        Map<Long, Quantities> map = new HashMap<>();
        for (SupplierReconcileRow row : rows) {
            map.put(row.supplierId(), quantityOf(row));
        }
        return map;
    }

    private Map<Long, Integer> groupPending(List<SupplierEvalRows.PendingRow> rows) {
        Map<Long, Integer> map = new HashMap<>();
        for (SupplierEvalRows.PendingRow row : rows) {
            map.put(row.supplierId(), nz(row.pendingCount()));
        }
        return map;
    }

    /** 名称优先取逐单快照，其次取对账行，最后取在途行（同一供应商三处快照可能不同，取先到的非空值）。 */
    private Map<Long, String> groupNames(List<SupplierEvalRows.EvalOrderRow> orders,
                                         List<SupplierReconcileRow> quantities,
                                         List<SupplierEvalRows.PendingRow> pendings) {
        Map<Long, String> names = new HashMap<>();
        for (SupplierEvalRows.EvalOrderRow row : orders) {
            putIfAbsent(names, row.supplierId(), row.supplierName());
        }
        for (SupplierReconcileRow row : quantities) {
            putIfAbsent(names, row.supplierId(), row.supplierName());
        }
        for (SupplierEvalRows.PendingRow row : pendings) {
            putIfAbsent(names, row.supplierId(), row.supplierName());
        }
        return names;
    }

    private static void putIfAbsent(Map<Long, String> names, Long key, String name) {
        if (name != null && !name.isBlank()) {
            names.putIfAbsent(key, name);
        }
    }

    private String supplierNameOf(List<SupplierEvalRows.EvalOrderRow> orders,
                                  List<SupplierReconcileRow> quantities,
                                  List<SupplierEvalRows.PendingRow> pendings) {
        String name = null;
        if (!orders.isEmpty()) {
            name = orders.get(0).supplierName();
        }
        if ((name == null || name.isBlank()) && !quantities.isEmpty()) {
            name = quantities.get(0).supplierName();
        }
        if ((name == null || name.isBlank()) && !pendings.isEmpty()) {
            name = pendings.get(0).supplierName();
        }
        return name;
    }

    private Quantities sumOf(java.util.Collection<Quantities> values) {
        int arrived = 0;
        int received = 0;
        int rejected = 0;
        int returned = 0;
        int missing = 0;
        BigDecimal amount = null;
        for (Quantities value : values) {
            arrived += value.arrived();
            received += value.received();
            rejected += value.rejected();
            returned += value.returned();
            missing += value.missingCost();
            amount = plus(amount, value.receivedAmount());
        }
        return new Quantities(arrived, received, rejected, returned, amount, missing);
    }

    private Quantities quantityOf(SupplierReconcileRow row) {
        return new Quantities(nz(row.arrivedQty()), nz(row.receivedQty()), nz(row.rejectedQty()),
                nz(row.returnedQty()), row.receivedAmount(), nz(row.missingCostCount()));
    }

    private Map<Long, String> supplierCodes() {
        List<SupplierCodeRow> rows = reconcileMapper.selectSupplierCodes();
        Map<Long, String> codes = new HashMap<>(rows.size() * 2);
        for (SupplierCodeRow row : rows) {
            if (row.id() != null && row.code() != null && !row.code().isBlank()) {
                codes.put(row.id(), row.code());
            }
        }
        return codes;
    }

    private static String codeOf(Map<Long, String> codes, Long supplierId) {
        return supplierId == null ? "" : codes.getOrDefault(supplierId, "");
    }

    private void assertSupplierExists(Long supplierId) {
        if (supplierId == null || supplierId == UNSPECIFIED_ID) {
            return;
        }
        if (reconcileMapper.countSupplier(supplierId) <= 0) {
            throw new BizException("供应商不存在：" + supplierId);
        }
    }

    // ---------- 参数 ----------

    /**
     * 把请求里的 {@code days} 原文转成整数：空串 / 非数字一律返回 {@code null}，交给
     * {@link #normalizeDays(Integer)} 回落默认值。
     *
     * <p>Controller 用 {@code String} 收参而不是 {@code Integer}：Spring 的类型转换失败会被全局兜底成
     * 500「系统繁忙」，`days=abc` 这种输入不该表现成服务器故障（M70 用 {@code parseDays} 发现了本页同类问题，
     * 两页一并收口）。
     */
    public static Integer parseDays(String raw) {
        return parseInt(raw);
    }

    /** {@code limit} 同 {@link #parseDays(String)}，但非数字报「条数只能是 1~20 条」而不是静默回落。 */
    public static Integer parseLimit(String raw) {
        Integer value = parseInt(raw);
        if (value == null && raw != null && !raw.trim().isEmpty()) {
            throw new BizException("条数只能是 1~" + MAX_LATE_LIMIT + " 条");
        }
        return value;
    }

    private static Integer parseInt(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static int normalizeDays(Integer days) {
        return days != null && DAYS.contains(days) ? days : DEFAULT_DAYS;
    }

    static String label(int days) {
        return "近 " + days + " 天";
    }

    static int normalizeLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LATE_LIMIT;
        }
        if (limit < 1 || limit > MAX_LATE_LIMIT) {
            throw new BizException("条数只能是 1~" + MAX_LATE_LIMIT + " 条");
        }
        return limit;
    }

    static LocalDateTime startOf(LocalDate from) {
        return from.atStartOfDay();
    }

    static LocalDateTime endOf(LocalDate to) {
        return to.plusDays(1).atStartOfDay();
    }

    private static BigDecimal plus(BigDecimal sum, BigDecimal value) {
        if (value == null) {
            return sum;
        }
        return sum == null ? value : sum.add(value);
    }

    static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 件数与金额的聚合（M60 的同源口径，本类不另算件数 SQL）。 */
    record Quantities(int arrived, int received, int rejected, int returned,
                      BigDecimal receivedAmount, int missingCost) {

        static final Quantities EMPTY = new Quantities(0, 0, 0, 0, null, 0);
    }
}
