package com.yichen.mall.refundanalysis.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.refundanalysis.dto.RefundAnalysisViews;
import com.yichen.mall.refundanalysis.mapper.RefundAnalysisQueryMapper;
import com.yichen.mall.refundanalysis.mapper.RefundAnalysisRows;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 售后退款归因（M87）：原因分布、SKU 排行与原因 × SKU 导出。
 *
 * <p><b>纯读、零建表零加列、无缓存</b>——所有数字从 {@code oms_refund}（单头金额与原因快照）、
 * {@code oms_refund_item}（SKU 与件数）、字典与主数据现算。加缓存会让「刚处理完的售后看不到数字」，
 * 同 M63 / M68 / M83 的结论。
 *
 * <p>七条硬口径（改必须连第 61 套 e2e 一起改）：
 * <ol>
 *   <li><b>时间锚点 = 申请时间</b>（{@code COALESCE(apply_time, created_at)}），与看板/结算按
 *       {@code refund_time}（钱什么时候退出去）的口径<b>不可直接对比</b>，也不许互相改写。</li>
 *   <li><b>计入状态</b> = {@link #STATUSES}（0/1/4/5/6/7/8）：已拒绝(2)、已撤销(3)、已超时关闭(9)
 *       都是「售后没成立」的终态，计入会让没发生的事情污染原因分布。这份常量只允许存在一处，
 *       SQL 由它派生。</li>
 *   <li><b>两套金额</b>：{@code refundAmount} 取单头实退金额（换货恒 0），{@code skuAmount} 取
 *       明细「单价 × 件数」并给换货归 0；{@code amountGap} 如实下发差额，不折算、不分摊
 *       （实测 86 张单里有 27 张两者不等：换货 22 张 + 走优惠的退款单 5 张）。</li>
 *   <li><b>件数是唯一跨类型可比指标</b>：SKU 排行主排序是件数，金额只做次排序——否则换货
 *       （金额 0）会全沉底。</li>
 *   <li><b>占比按件数</b>（不是金额，金额分母会被换货的 0 稀释），scale 1、{@code HALF_UP}，
 *       不凑整。</li>
 *   <li><b>未分类</b> = 原因码为空或字典失效，作为一等分组恒排最后、计入合计。</li>
 *   <li><b>不做退款率</b>：缺唯一的「已付款销售件数」分母，硬做就是第二套数字（见设计 §2.7）。</li>
 * </ol>
 */
@Service
public class RefundAnalysisService {

    /** 计入归因的售后状态（设计 §2.2）：唯一一份，SQL 由它派生。 */
    static final List<Integer> STATUSES = List.of(0, 1, 4, 5, 6, 7, 8);

    /** 「未分类」在筛选参数里的保留字（空串表达「不传」，故用保留字表达「只看未分类」）。 */
    static final String UNCLASSIFIED = "UNCLASSIFIED";

    /** 未分类分组的展示名。 */
    static final String UNCLASSIFIED_LABEL = "未分类";

    /** SKU 排行默认条数。 */
    static final int DEFAULT_LIMIT = 50;

    /** SKU 排行条数上限。 */
    static final int MAX_LIMIT = 200;

    /** 统计区间最大跨度（含首尾）。 */
    static final long MAX_SPAN_DAYS = 366L;

    /** 导出行数护栏（原因 × SKU 组合）。 */
    static final long MAX_EXPORT_ROWS = 20000L;

    /** 关键字最大长度（同 M21 / M62 的 keyword 约定）。 */
    static final int MAX_KEYWORD = 32;

    /** 原因编码最大长度（与 {@code oms_refund.reason_code} 同宽）。 */
    static final int MAX_REASON_CODE = 32;

    private static final int SCALE_AMOUNT = 2;

    private static final int SCALE_RATIO = 1;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 最常见原因择优：件数多者胜 → 字典 sort_no 小者胜 → 编码字典序（未分类空码排最后）。 */
    private static final Comparator<RefundAnalysisRows.SkuReasonRow> TOP_REASON =
            Comparator.comparingLong((RefundAnalysisRows.SkuReasonRow r) -> nz(r.qty())).reversed()
                    .thenComparingInt(r -> r.sortNo() == null ? Integer.MAX_VALUE : r.sortNo())
                    .thenComparing(r -> r.code() == null ? "" : r.code());

    /** 原因分布排序：未分类恒最后 → 件数 desc → 金额 desc → 编码 asc。 */
    private static final Comparator<RefundAnalysisViews.Reason> REASON_ORDER =
            Comparator.comparing((RefundAnalysisViews.Reason r) -> r.code().isEmpty())
                    .thenComparing(RefundAnalysisViews.Reason::qty, Comparator.reverseOrder())
                    .thenComparing(RefundAnalysisViews.Reason::amount, Comparator.reverseOrder())
                    .thenComparing(RefundAnalysisViews.Reason::code);

    private final RefundAnalysisQueryMapper queryMapper;

    private final CsvCodec csvCodec;

    public RefundAnalysisService(RefundAnalysisQueryMapper queryMapper, CsvCodec csvCodec) {
        this.queryMapper = queryMapper;
        this.csvCodec = csvCodec;
    }

    /** 概览：一次单头聚合 + 一次明细聚合 + 原因分组 + 原因 SKU 数，全部 KPI 在内存算完。 */
    public RefundAnalysisViews.Summary summary(String from, String to, String type, String reasonCode) {
        Filter filter = filterOf(from, to, type, reasonCode);
        RefundAnalysisRows.SummaryRow head = queryMapper.summaryOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());
        RefundAnalysisRows.ItemAggRow items = queryMapper.itemAggOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());
        List<RefundAnalysisRows.ReasonRow> heads = queryMapper.reasonsOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());
        List<RefundAnalysisRows.ReasonSkuRow> skuCounts = queryMapper.reasonSkuCountsOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());

        Map<String, Long> skuCountByCode = new HashMap<>();
        for (RefundAnalysisRows.ReasonSkuRow row : skuCounts) {
            skuCountByCode.put(codeOf(row.code()), nz(row.skuCount()));
        }

        long totalQty = nz(head == null ? null : head.refundQty());
        List<RefundAnalysisViews.Reason> reasons = new ArrayList<>();
        for (RefundAnalysisRows.ReasonRow row : heads) {
            reasons.add(new RefundAnalysisViews.Reason(
                    codeOf(row.code()),
                    nameOf(row.code(), row.name()),
                    nz(row.qty()),
                    money(row.amount()),
                    nz(row.refundCount()),
                    skuCountByCode.getOrDefault(codeOf(row.code()), 0L),
                    ratio(nz(row.qty()), totalQty)));
        }
        reasons.sort(REASON_ORDER);

        BigDecimal refundAmount = money(head == null ? null : head.refundAmount());
        BigDecimal skuAmount = money(items == null ? null : items.skuAmount());
        return new RefundAnalysisViews.Summary(
                filter.from().toString(),
                filter.to().toString(),
                nz(head == null ? null : head.refundCount()),
                totalQty,
                refundAmount,
                skuAmount,
                skuAmount.subtract(refundAmount).setScale(SCALE_AMOUNT, RoundingMode.HALF_UP),
                nz(items == null ? null : items.skuCount()),
                nz(head == null ? null : head.exchangeQty()),
                nz(head == null ? null : head.unclassifiedCount()),
                reasons);
    }

    /** SKU 排行：{@code total} 为分组总数，{@code amountTotal} 为全量商品金额（不受 keyword / limit 影响）。 */
    public RefundAnalysisViews.SkuRanking skus(String from, String to, String type, String reasonCode,
                                              String keyword, String limit) {
        Filter filter = filterOf(from, to, type, reasonCode);
        String trimmed = keywordOf(keyword);
        int size = limitOf(limit);
        List<RefundAnalysisRows.SkuRow> rows = queryMapper.skuRowsOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(),
                filter.unclassified(), trimmed, size);
        long total = queryMapper.skuTotalOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(),
                filter.unclassified(), trimmed);
        RefundAnalysisRows.ItemAggRow items = queryMapper.itemAggOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());

        List<Long> skuIds = new ArrayList<>();
        for (RefundAnalysisRows.SkuRow row : rows) {
            skuIds.add(row.skuId());
        }
        Map<Long, RefundAnalysisRows.SkuReasonRow> top = topReasonsOf(filter, skuIds);

        List<RefundAnalysisViews.Sku> views = new ArrayList<>();
        for (RefundAnalysisRows.SkuRow row : rows) {
            RefundAnalysisRows.SkuReasonRow best = top.get(row.skuId());
            views.add(new RefundAnalysisViews.Sku(
                    row.skuId(),
                    nullToEmpty(row.skuNo()),
                    nullToEmpty(row.skuName()),
                    nullToEmpty(row.spuName()),
                    row.supplierId() == null ? 0L : row.supplierId(),
                    nullToEmpty(row.supplierName()),
                    nz(row.qty()),
                    money(row.amount()),
                    nz(row.refundCount()),
                    row.lastApplyTime() == null ? "" : row.lastApplyTime().format(MINUTE),
                    best == null ? "" : codeOf(best.code()),
                    best == null ? "" : nameOf(best.code(), best.name())));
        }
        return new RefundAnalysisViews.SkuRanking(
                views, total, total > views.size(),
                money(items == null ? null : items.skuAmount()));
    }

    /**
     * 导出「原因 × SKU」组合（9 列，UTF-8 BOM）。
     *
     * <p>金额列用 {@code skuAmount} 口径（换货 0），与 SKU 排行一致；未分类行 code 写空、name 写「未分类」；
     * 未指定供应商写空串（同 M60 的 CSV 口径，不写「未指定」标签，避免运营在 Excel 里当成供应商名）。
     */
    public byte[] export(String from, String to, String type, String reasonCode) {
        Filter filter = filterOf(from, to, type, reasonCode);
        long rows = queryMapper.exportRowsCount(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());
        if (rows > MAX_EXPORT_ROWS) {
            throw new BizException("明细超过 " + MAX_EXPORT_ROWS + " 行，请缩小统计区间后再导出");
        }
        List<RefundAnalysisRows.ExportRow> data = queryMapper.exportRowsOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(), filter.unclassified());
        List<List<String>> lines = new ArrayList<>();
        lines.add(List.of("reasonCode", "reasonName", "skuNo", "skuName", "spuName", "supplierName",
                "qty", "amount", "count"));
        for (RefundAnalysisRows.ExportRow row : data) {
            lines.add(List.of(
                    codeOf(row.code()),
                    nameOf(row.code(), row.name()),
                    nullToEmpty(row.skuNo()),
                    nullToEmpty(row.skuName()),
                    nullToEmpty(row.spuName()),
                    nullToEmpty(row.supplierName()),
                    String.valueOf(nz(row.qty())),
                    money(row.amount()).toPlainString(),
                    String.valueOf(nz(row.refundCount()))));
        }
        return (CsvCodec.BOM + csvCodec.build(lines)).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 参数解析 ----------

    /**
     * 解析 {@code yyyy-MM-dd}（严格 ISO 日期）。
     *
     * <p>不用 Spring 的 {@code LocalDate} 参数绑定：类型转换失败会走兜底异常处理变成 HTTP 500
     * 「系统繁忙」，而这里要的是可读的中文业务错误「日期格式不正确」（M60 的坑）。
     */
    public static LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            throw new BizException("日期格式不正确");
        }
        try {
            return LocalDate.parse(text.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            throw new BizException("日期格式不正确");
        }
    }

    /** 筛选条件（窗口左闭右开 + 类型 + 原因，已归一）。 */
    private record Filter(LocalDate from, LocalDate to, Integer type, String code, boolean unclassified) {

        LocalDateTime start() {
            return from.atStartOfDay();
        }

        LocalDateTime end() {
            return to.plusDays(1).atStartOfDay();
        }
    }

    private static Filter filterOf(String from, String to, String type, String reasonCode) {
        LocalDate start = parseDate(from);
        LocalDate end = parseDate(to);
        if (start.isAfter(end)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_SPAN_DAYS) {
            throw new BizException("统计区间不能超过 " + MAX_SPAN_DAYS + " 天");
        }
        Integer parsedType = typeOf(type);
        String raw = reasonCode == null || reasonCode.isBlank() ? null : reasonCode.trim();
        if (raw != null && UNCLASSIFIED.equalsIgnoreCase(raw)) {
            return new Filter(start, end, parsedType, null, true);
        }
        if (raw != null && raw.length() > MAX_REASON_CODE) {
            throw new BizException("原因编码不能超过 " + MAX_REASON_CODE + " 个字符");
        }
        return new Filter(start, end, parsedType,
                raw == null ? null : raw.toUpperCase(java.util.Locale.ROOT), false);
    }

    private static Integer typeOf(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        String value = type.trim();
        if (!value.equals("1") && !value.equals("2") && !value.equals("3")) {
            throw new BizException("售后类型只能是 1（仅退款）/ 2（退货退款）/ 3（换货）");
        }
        return Integer.valueOf(value);
    }

    private static int limitOf(String limit) {
        if (limit == null || limit.isBlank()) {
            return DEFAULT_LIMIT;
        }
        int value;
        try {
            value = Integer.parseInt(limit.trim());
        } catch (NumberFormatException e) {
            return DEFAULT_LIMIT;
        }
        if (value < 1 || value > MAX_LIMIT) {
            throw new BizException("排行条数只能是 1~" + MAX_LIMIT + " 条");
        }
        return value;
    }

    private static String keywordOf(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String value = keyword.trim();
        if (value.length() > MAX_KEYWORD) {
            throw new BizException("关键字不能超过 " + MAX_KEYWORD + " 个字符");
        }
        return value;
    }

    // ---------- 内部 ----------

    /** 这批 SKU 各自最常见的原因；{@code skuIds} 为空时直接返回空表（不发 SQL）。 */
    private Map<Long, RefundAnalysisRows.SkuReasonRow> topReasonsOf(Filter filter, List<Long> skuIds) {
        Map<Long, RefundAnalysisRows.SkuReasonRow> top = new HashMap<>();
        if (skuIds.isEmpty()) {
            return top;
        }
        List<RefundAnalysisRows.SkuReasonRow> all = queryMapper.skuReasonsOf(
                filter.start(), filter.end(), STATUSES, filter.type(), filter.code(),
                filter.unclassified(), skuIds);
        for (RefundAnalysisRows.SkuReasonRow row : all) {
            top.merge(row.skuId(), row, (current, candidate) ->
                    TOP_REASON.compare(candidate, current) < 0 ? candidate : current);
        }
        return top;
    }

    /** 未分类归一：空码与 {@code UNCLASSIFIED} 一律是空串，页面上是单独一组。 */
    private static String codeOf(String code) {
        return code == null || code.isBlank() ? "" : code;
    }

    private static String nameOf(String code, String name) {
        if (code == null || code.isBlank()) {
            return UNCLASSIFIED_LABEL;
        }
        return name == null || name.isBlank() ? code : name;
    }

    /** 占比：件数 / 全部件数 × 100，scale 1；分母为 0 时 {@code null}（算不出，不写 0）。 */
    private static BigDecimal ratio(long qty, long totalQty) {
        if (totalQty <= 0) {
            return null;
        }
        return BigDecimal.valueOf(qty).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(totalQty), SCALE_RATIO, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null
                ? BigDecimal.ZERO.setScale(SCALE_AMOUNT, RoundingMode.HALF_UP)
                : value.setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
    }

    private static long nz(Long value) {
        return value == null ? 0L : value;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
