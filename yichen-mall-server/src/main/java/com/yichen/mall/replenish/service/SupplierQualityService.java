package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.SupplierQualityRows;
import com.yichen.mall.replenish.dto.SupplierQualityViews;
import com.yichen.mall.replenish.dto.SupplierReconcileViews;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import com.yichen.mall.replenish.mapper.SupplierQualityQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierReconcileQueryMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 供应商质量分级（M70，纯读）：按供应商给出合格 / 让步 / 拒收三分、退货处理、A/B/C 评级与环比趋势。
 *
 * <p>六条硬口径：
 * <ol>
 *   <li><b>主体是到货明细行</b>：只有明细行同时带 {@code qualified_qty / conceded_qty / rejected_qty}，
 *       且 {@code arrived = qualified + conceded + rejected}（M58 硬不变量）只在行上成立；</li>
 *   <li><b>时间锚点 = 到货时间</b>（{@code receipt.created_at}），与 M60 对账、M69 交付绩效同源，
 *       所以同窗口的到货 / 入库 / 拒收三件数与 M69 必然相等；</li>
 *   <li><b>让步率单列</b>：M69 复用对账聚合拿不到让步件数、只能并进入库率，本版自己写 SQL 就拆开；</li>
 *   <li><b>评级是固定阈值的离散结论，不做权重</b>：样本 100 件、拒收 2%/5%、退货 50%，判定顺序 C → A → B，
 *       样本不足时给 {@code null}（「不知道」不等于「B」）；</li>
 *   <li><b>环比用紧邻的等长窗口</b>，同一个 SQL 方法调两次；趋势带宽 0.50 个百分点（差太小不算变化）；</li>
 *   <li><b>纯读</b>：不写任何业务表、不写 {@code pms_stock_log}、不改补货单状态。</li>
 * </ol>
 *
 * <p>{@code supplierId} 约定同 M60/M69：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤；
 * 详情接口里 {@code null} 与 {@code 0} 等价，都表示「未指定供应商」组。
 */
@Service
public class SupplierQualityService {

    /** 支持的区间档位（与 M69 一致，采购复盘按季度/半年）。 */
    static final List<Integer> DAYS = List.of(30, 90, 180);

    static final int DEFAULT_DAYS = 90;

    /** 详情清单上限（再多请缩小区间）。 */
    static final int MAX_DETAIL_ROWS = 100;

    static final int DEFAULT_WORST_LIMIT = 10;

    static final int MAX_WORST_LIMIT = 20;

    /** 评级样本门槛：到货不足这么多件不评级（3 件里退 1 件不构成结论）。 */
    static final int MIN_GRADE_ARRIVED = 100;

    /** A 档：拒收率不高于它（= 合格率 98%），且退货率不高于 {@link #A_RETURN_PERCENT}。 */
    static final BigDecimal A_REJECT_PERCENT = new BigDecimal("2.00");

    static final BigDecimal A_RETURN_PERCENT = new BigDecimal("20.00");

    /** C 档：拒收率不低于它（与 M69 的 watch 阈值同值，避免两页结论打架）。 */
    static final BigDecimal C_REJECT_PERCENT = new BigDecimal("5.00");

    /** C 档：或退货率高于它——「拒收的货一半以上退回去了」是供应商认账问题，比拒收本身更严重。 */
    static final BigDecimal C_RETURN_PERCENT = new BigDecimal("50.00");

    /** 趋势带宽（百分点）：差不到 0.5 个百分点算持平，质量率本身有波动。 */
    static final BigDecimal TREND_BAND = new BigDecimal("0.50");

    /** 「未指定供应商」的过滤值（0 不是合法自增 id，同 M60/M69）。 */
    static final long UNSPECIFIED_ID = 0L;

    private static final String GRADE_A = "A";

    private static final String GRADE_B = "B";

    private static final String GRADE_C = "C";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 排序：未指定最后 → C 档优先（A 最后、样本不足垫底） → 拒收率 desc（null 最后） → 到货件 desc → id asc。 */
    private static final Comparator<SupplierQualityViews.SupplierRow> ROW_ORDER =
            Comparator.comparing((SupplierQualityViews.SupplierRow r) -> r.supplierId() == null)
                    .thenComparingInt(r -> gradeRank(r.grade()))
                    .thenComparing(r -> r.metrics().rejectRate(), Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(r -> r.metrics().arrivedQty(), Comparator.reverseOrder())
                    .thenComparing(r -> r.supplierId() == null ? Long.MAX_VALUE : r.supplierId());

    private final SupplierQualityQueryMapper qualityMapper;
    private final SupplierReconcileQueryMapper reconcileMapper;

    public SupplierQualityService(SupplierQualityQueryMapper qualityMapper,
                                  SupplierReconcileQueryMapper reconcileMapper) {
        this.qualityMapper = qualityMapper;
        this.reconcileMapper = reconcileMapper;
    }

    /** 排行榜 + 合计（含与上一等长窗口的环比）。 */
    public SupplierQualityViews.Summary summary(Integer days, Long supplierId) {
        int span = normalizeDays(days);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);
        assertSupplierExists(supplierId);

        Map<Long, SupplierQualityRows.SupplierQtyRow> current = groupCurrent(
                qualityMapper.selectBySupplier(startOf(from), endOf(to), supplierId));
        Map<Long, SupplierQualityRows.SupplierQtyRow> previous = groupCurrent(
                qualityMapper.selectBySupplier(startOf(from.minusDays(span)), startOf(from), supplierId));
        Map<Long, String> codes = supplierCodes();

        List<SupplierQualityViews.SupplierRow> rows = new ArrayList<>(current.size());
        for (SupplierQualityRows.SupplierQtyRow row : current.values()) {
            SupplierQualityViews.Metrics metrics = metricsOf(row);
            SupplierQualityViews.Compare prev = compareOf(previous.get(row.supplierId()), metrics);
            String grade = gradeOf(metrics);
            String prevGrade = previous.containsKey(row.supplierId())
                    ? gradeOf(metricsOf(previous.get(row.supplierId()))) : null;
            Integer trend = trendOf(metrics.rejectRate(), prev.rejectRate());
            Integer gradeChange = gradeChangeOf(grade, prevGrade);
            rows.add(new SupplierQualityViews.SupplierRow(row.supplierId(), codeOf(codes, row.supplierId()),
                    SupplierReconcileViews.nameOf(row.supplierId(), row.supplierName()),
                    grade, metrics, prev, trend, gradeChange, watchOf(grade, trend)));
        }
        rows.sort(ROW_ORDER);

        SupplierQualityViews.Metrics totals = metricsOf(sumOf(current.values()));
        return new SupplierQualityViews.Summary(span, label(span), from, to, totals, rows);
    }

    /** 单供应商详情：指标 + 环比 + 分月序列 + 到货明细（最多 100 行）。 */
    public SupplierQualityViews.Detail detail(Long supplierId, Integer days) {
        int span = normalizeDays(days);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);
        // 详情接口里 null 与 0 都是「未指定供应商」组；mapper 的 null 是「全部」，所以这里必须转成 0
        Long target = supplierId != null && supplierId != UNSPECIFIED_ID ? supplierId : null;
        assertSupplierExists(target);
        Long queryId = target == null ? UNSPECIFIED_ID : target;

        List<SupplierQualityRows.SupplierQtyRow> current =
                qualityMapper.selectBySupplier(startOf(from), endOf(to), queryId);
        List<SupplierQualityRows.SupplierQtyRow> previous =
                qualityMapper.selectBySupplier(startOf(from.minusDays(span)), startOf(from), queryId);
        List<SupplierQualityRows.QualityLineRow> lines =
                qualityMapper.selectLines(startOf(from), endOf(to), queryId);
        List<SupplierQualityRows.MonthQualityRow> monthly =
                qualityMapper.selectMonthly(startOf(from), endOf(to), queryId);

        SupplierQualityRows.SupplierQtyRow row = current.isEmpty() ? null : current.get(0);
        SupplierQualityViews.Metrics metrics = row == null ? metricsOf(Totals.EMPTY) : metricsOf(row);
        SupplierQualityViews.Compare prev = compareOf(previous.isEmpty() ? null : previous.get(0), metrics);
        String grade = gradeOf(metrics);
        String prevGrade = previous.isEmpty() ? null : gradeOf(metricsOf(previous.get(0)));

        String name = nameOf(row, previous);
        boolean truncated = lines.size() > MAX_DETAIL_ROWS;
        List<SupplierQualityRows.QualityLineRow> head = truncated ? lines.subList(0, MAX_DETAIL_ROWS) : lines;
        List<SupplierQualityViews.DetailLine> detailLines = new ArrayList<>(head.size());
        for (SupplierQualityRows.QualityLineRow line : head) {
            detailLines.add(new SupplierQualityViews.DetailLine(line.replenishNo(), line.skuNo(), line.skuName(),
                    line.arrivedAt(), nz(line.arrivedQty()), nz(line.qualifiedQty()), nz(line.concededQty()),
                    nz(line.rejectedQty()), nz(line.returnedQty()), line.amount()));
        }
        return new SupplierQualityViews.Detail(target, codeOf(supplierCodes(), target),
                SupplierReconcileViews.nameOf(target, name), span, label(span), grade, metrics, prev,
                trendOf(metrics.rejectRate(), prev.rejectRate()), gradeChangeOf(grade, prevGrade),
                monthsOf(monthly), detailLines, truncated);
    }

    /** 质量最差的到货行（跨供应商，按拒收件数倒序）。 */
    public SupplierQualityViews.Worst worst(Integer days, Integer limit) {
        int span = normalizeDays(days);
        int size = normalizeLimit(limit);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(span - 1L);

        List<SupplierQualityRows.QualityLineRow> lines =
                qualityMapper.selectLines(startOf(from), endOf(to), null);
        List<SupplierQualityViews.WorstItem> items = new ArrayList<>();
        for (SupplierQualityRows.QualityLineRow line : lines) {
            if (nz(line.rejectedQty()) <= 0) {
                continue;
            }
            items.add(new SupplierQualityViews.WorstItem(line.replenishNo(), line.skuNo(), line.skuName(),
                    line.supplierId(),
                    SupplierReconcileViews.nameOf(line.supplierId(), line.supplierName()),
                    line.arrivedAt(), nz(line.arrivedQty()), nz(line.rejectedQty()),
                    percentOf(nz(line.rejectedQty()), nz(line.arrivedQty()))));
        }
        items.sort(Comparator.comparing(SupplierQualityViews.WorstItem::rejectedQty, Comparator.reverseOrder())
                .thenComparing(SupplierQualityViews.WorstItem::arrivedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SupplierQualityViews.WorstItem::replenishNo));
        return new SupplierQualityViews.Worst(span, label(span),
                items.size() > size ? new ArrayList<>(items.subList(0, size)) : items);
    }

    // ---------- 指标 ----------

    /** 一套指标：三分率分母都是到货件数（三者之和 100），退货两率分母是拒收件数。 */
    SupplierQualityViews.Metrics metricsOf(SupplierQualityRows.SupplierQtyRow row) {
        if (row == null) {
            return metricsOf(Totals.EMPTY);
        }
        return metricsOf(new Totals(nz(row.arrivedQty()), nz(row.qualifiedQty()), nz(row.concededQty()),
                nz(row.rejectedQty()), nz(row.returnedQty()), row.receivedAmount(), nz(row.missingCostRows())));
    }

    SupplierQualityViews.Metrics metricsOf(Totals totals) {
        int received = totals.qualified() + totals.conceded();
        int pendingReturn = Math.max(totals.rejected() - totals.returned(), 0);
        return new SupplierQualityViews.Metrics(
                totals.arrived(), totals.qualified(), totals.conceded(), totals.rejected(),
                received, totals.returned(), pendingReturn,
                percentOf(totals.qualified(), totals.arrived()),
                percentOf(totals.conceded(), totals.arrived()),
                percentOf(totals.rejected(), totals.arrived()),
                percentOf(received, totals.arrived()),
                percentOf(totals.returned(), totals.rejected()),
                percentOf(pendingReturn, totals.rejected()),
                totals.amount(), totals.missing());
    }

    /**
     * 评级（固定阈值，不做权重）：
     *
     * <pre>
     * 样本不足（到货 &lt; 100 件）           → null
     * C 待整改：拒收率 &gt;= 5.00 或 退货率 &gt; 50.00
     * A 稳定  ：拒收率 &lt;= 2.00 且（退货率 &lt;= 20.00 或无拒收）
     * B 观察  ：其余
     * </pre>
     *
     * <p>先判 C 再判 A，二者条件互斥（{@code >= 5} 与 {@code <= 2}），所以每行恰好落一档或「样本不足」。
     */
    static String gradeOf(SupplierQualityViews.Metrics metrics) {
        if (nz(metrics.arrivedQty()) < MIN_GRADE_ARRIVED) {
            return null;
        }
        BigDecimal reject = metrics.rejectRate();
        BigDecimal ret = metrics.returnRate();
        if (reject != null && reject.compareTo(C_REJECT_PERCENT) >= 0) {
            return GRADE_C;
        }
        if (ret != null && ret.compareTo(C_RETURN_PERCENT) > 0) {
            return GRADE_C;
        }
        if (reject != null && reject.compareTo(A_REJECT_PERCENT) <= 0
                && (ret == null || ret.compareTo(A_RETURN_PERCENT) <= 0)) {
            return GRADE_A;
        }
        return GRADE_B;
    }

    /** 趋势：1 改善（delta &lt;= −0.50）/ 2 恶化（&gt;= +0.50）/ 0 持平 / null 任一期没有拒收率。 */
    static Integer trendOf(BigDecimal current, BigDecimal previous) {
        if (current == null || previous == null) {
            return null;
        }
        BigDecimal delta = current.subtract(previous);
        if (delta.compareTo(TREND_BAND.negate()) <= 0) {
            return 1;
        }
        if (delta.compareTo(TREND_BAND) >= 0) {
            return 2;
        }
        return 0;
    }

    /** 评级变化：1 升级 / 2 降级 / 0 不变 / null 任一期样本不足。 */
    static Integer gradeChangeOf(String current, String previous) {
        if (current == null || previous == null) {
            return null;
        }
        int now = gradeOrder(current);
        int before = gradeOrder(previous);
        if (now == before) {
            return 0;
        }
        return now < before ? 1 : 2;
    }

    /** 关注：C 档，或拒收率恶化。 */
    static boolean watchOf(String grade, Integer trend) {
        return GRADE_C.equals(grade) || Integer.valueOf(2).equals(trend);
    }

    /** 分月序列（按到货时间归月，件数与供应商行同源）。 */
    List<SupplierQualityViews.MonthRow> monthsOf(List<SupplierQualityRows.MonthQualityRow> monthly) {
        List<SupplierQualityViews.MonthRow> rows = new ArrayList<>(monthly.size());
        for (SupplierQualityRows.MonthQualityRow row : monthly) {
            int arrived = nz(row.arrivedQty());
            int rejected = nz(row.rejectedQty());
            rows.add(new SupplierQualityViews.MonthRow(row.month(), arrived, nz(row.qualifiedQty()),
                    nz(row.concededQty()), rejected, percentOf(rejected, arrived),
                    percentOf(nz(row.concededQty()), arrived), nz(row.returnedQty())));
        }
        return rows;
    }

    // ---------- 装配 ----------

    private SupplierQualityViews.Compare compareOf(SupplierQualityRows.SupplierQtyRow previousRow,
                                                   SupplierQualityViews.Metrics current) {
        if (previousRow == null) {
            return new SupplierQualityViews.Compare(null, null, null, null);
        }
        SupplierQualityViews.Metrics prev = metricsOf(previousRow);
        BigDecimal delta = current.rejectRate() == null || prev.rejectRate() == null
                ? null : current.rejectRate().subtract(prev.rejectRate());
        return new SupplierQualityViews.Compare(nz(previousRow.arrivedQty()), prev.rejectRate(),
                prev.concedeRate(), delta);
    }

    private Map<Long, SupplierQualityRows.SupplierQtyRow> groupCurrent(
            List<SupplierQualityRows.SupplierQtyRow> rows) {
        Map<Long, SupplierQualityRows.SupplierQtyRow> map = new LinkedHashMap<>(rows.size() * 2);
        for (SupplierQualityRows.SupplierQtyRow row : rows) {
            map.put(row.supplierId(), row);
        }
        return map;
    }

    private Totals sumOf(java.util.Collection<SupplierQualityRows.SupplierQtyRow> rows) {
        int arrived = 0;
        int qualified = 0;
        int conceded = 0;
        int rejected = 0;
        int returned = 0;
        int missing = 0;
        BigDecimal amount = null;
        for (SupplierQualityRows.SupplierQtyRow row : rows) {
            arrived += nz(row.arrivedQty());
            qualified += nz(row.qualifiedQty());
            conceded += nz(row.concededQty());
            rejected += nz(row.rejectedQty());
            returned += nz(row.returnedQty());
            missing += nz(row.missingCostRows());
            amount = plus(amount, row.receivedAmount());
        }
        return new Totals(arrived, qualified, conceded, rejected, returned, amount, missing);
    }

    /** 名称优先取本期快照，其次上期（本期无到货时仍能显示名字）。 */
    private String nameOf(SupplierQualityRows.SupplierQtyRow current,
                          List<SupplierQualityRows.SupplierQtyRow> previous) {
        if (current != null && current.supplierName() != null && !current.supplierName().isBlank()) {
            return current.supplierName();
        }
        if (!previous.isEmpty() && previous.get(0).supplierName() != null
                && !previous.get(0).supplierName().isBlank()) {
            return previous.get(0).supplierName();
        }
        return null;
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
     * 把请求里的 {@code days} 原文转成整数：空串 / 非数字一律返回 {@code null}，
     * 交给 {@link #normalizeDays(Integer)} 回落默认值。
     *
     * <p>Controller 用 {@code String} 收参而不是 {@code Integer}：Spring 的类型转换失败会被全局兜底成
     * 500「系统繁忙」（M60 / M69 都踩过），自己转之后非法输入只是回落，不会把用户输入变成服务器故障。
     */
    public static Integer parseDays(String raw) {
        return parseInt(raw);
    }

    /**
     * {@code limit} 与 {@link #parseDays(String)} 同法转整数，但非数字要报「条数只能是 1~20 条」：
     * 条数传错属于调用方错误，静默回落成默认 10 条会让人以为筛选生效了。
     */
    public static Integer parseLimit(String raw) {
        Integer value = parseInt(raw);
        if (value == null && raw != null && !raw.trim().isEmpty()) {
            throw new BizException("条数只能是 1~" + MAX_WORST_LIMIT + " 条");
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
            return DEFAULT_WORST_LIMIT;
        }
        if (limit < 1 || limit > MAX_WORST_LIMIT) {
            throw new BizException("条数只能是 1~" + MAX_WORST_LIMIT + " 条");
        }
        return limit;
    }

    static LocalDateTime startOf(LocalDate date) {
        return date.atStartOfDay();
    }

    static LocalDateTime endOf(LocalDate date) {
        return date.plusDays(1).atStartOfDay();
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

    /** 百分数（scale 2）；分母为 0 返回 null——「没有样本」不是「0%」。 */
    static BigDecimal percentOf(long part, long total) {
        if (total <= 0) {
            return null;
        }
        return BigDecimal.valueOf(part).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    /** 排序用的档位序：C 最靠前（最该整改），样本不足垫底。 */
    private static int gradeRank(String grade) {
        if (GRADE_C.equals(grade)) {
            return 0;
        }
        if (GRADE_B.equals(grade)) {
            return 1;
        }
        if (GRADE_A.equals(grade)) {
            return 2;
        }
        return 3;
    }

    /** 评级好坏的序（A 最好）：用于判断升级 / 降级。 */
    private static int gradeOrder(String grade) {
        if (GRADE_A.equals(grade)) {
            return 1;
        }
        return GRADE_B.equals(grade) ? 2 : 3;
    }

    /** 件数与金额的累加单元（供应商行与合计行共用）。 */
    record Totals(int arrived, int qualified, int conceded, int rejected, int returned,
                  BigDecimal amount, int missing) {

        static final Totals EMPTY = new Totals(0, 0, 0, 0, 0, null, 0);
    }
}
