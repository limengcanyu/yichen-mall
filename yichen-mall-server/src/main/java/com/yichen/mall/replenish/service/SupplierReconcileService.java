package com.yichen.mall.replenish.service;

import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.SupplierReconcileViews;
import com.yichen.mall.replenish.mapper.SupplierCodeRow;
import com.yichen.mall.replenish.mapper.SupplierReconcileDetailRow;
import com.yichen.mall.replenish.mapper.SupplierReconcileQueryMapper;
import com.yichen.mall.replenish.mapper.SupplierReconcileRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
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
import java.util.Locale;
import java.util.Map;

/**
 * 供应商对账（M60）：按「供应商 × 到货时间窗」汇总到货 / 入库 / 拒收 / 已退 / 待退。
 *
 * <p>五条硬口径：
 * <ol>
 *   <li><b>时间锚点 = 到货时间</b>：窗口落在 {@code pms_replenish_receipt.created_at ∈ [from, to+1)}，
 *       退货确认时间不参与归集；</li>
 *   <li><b>供应商归属 = 补货单快照</b>：{@code supplier_id} 为空归「未指定供应商」一等分组，
 *       单独成行、排最后、计入合计；</li>
 *   <li><b>已退 / 待退只读 {@code returned_qty}</b>（M59 额度唯一计数列），不 join 退货单——
 *       join 就是第二套口径，还会把已取消的退货单算进来；</li>
 *   <li><b>纯读</b>：本版不写任何业务表、不写库存流水、不动额度列；</li>
 *   <li><b>合计由供应商行 Java 累加</b>，不写第二条汇总 SQL，避免两条 SQL 口径漂移。</li>
 * </ol>
 *
 * <p>{@code supplierId} 约定：{@code null} 全部、{@code 0} 只看「未指定供应商」组、其余按 id 过滤。
 */
@Service
public class SupplierReconcileService {

    /** 统计区间上限（含首含尾共 366 天）。 */
    static final int MAX_DAYS = 366;

    /** 关键词上限（与其它管理端列表一致）。 */
    private static final int MAX_KEYWORD = 32;

    /** 单次导出明细行上限：超了提示缩小窗口（大体量应改异步导出，属下一版）。 */
    static final long MAX_EXPORT_ROWS = 20000L;

    /** 明细默认页大小。 */
    private static final long DEFAULT_PAGE_SIZE = 10;

    /** 「未指定供应商」在过滤参数里的约定值（0 不是合法自增 id）。 */
    static final long UNSPECIFIED_ID = 0L;

    /** 排序：拒收 desc → 到货 desc → 未指定最后 → supplierId asc。 */
    private static final Comparator<SupplierReconcileViews.SupplierRow> ROW_ORDER =
            Comparator.comparing((SupplierReconcileViews.SupplierRow r) -> r.supplierId() == null)
                    .thenComparing(SupplierReconcileViews.SupplierRow::rejectedQty, Comparator.reverseOrder())
                    .thenComparing(SupplierReconcileViews.SupplierRow::arrivedQty, Comparator.reverseOrder())
                    .thenComparing(r -> r.supplierId() == null ? Long.MAX_VALUE : r.supplierId());

    private final SupplierReconcileQueryMapper queryMapper;
    private final CsvCodec csvCodec;

    public SupplierReconcileService(SupplierReconcileQueryMapper queryMapper, CsvCodec csvCodec) {
        this.queryMapper = queryMapper;
        this.csvCodec = csvCodec;
    }

    /** 供应商 × 时间窗汇总 + 全店合计。 */
    public SupplierReconcileViews.Summary summary(LocalDate from, LocalDate to,
                                                  Long supplierId, String keyword) {
        validateRange(from, to);
        String kw = normalizeKeyword(keyword);
        assertSupplierExists(supplierId);
        List<SupplierReconcileRow> rows = queryMapper.summarize(startOf(from), endOf(to), supplierId, kw);
        return new SupplierReconcileViews.Summary(from, to, totalsOf(rows), rowsOf(rows));
    }

    /** 逐到货明细行（分页）。 */
    public PageResult<SupplierReconcileViews.DetailRow> detail(LocalDate from, LocalDate to,
                                                               Long supplierId, String keyword, String skuNo,
                                                               long pageNo, long pageSize) {
        validateRange(from, to);
        String kw = normalizeKeyword(keyword);
        String sku = normalizeSkuNo(skuNo);
        assertSupplierExists(supplierId);
        long size = PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE);
        long page = PageQuery.pageNo(pageNo);
        long total = queryMapper.countDetails(startOf(from), endOf(to), supplierId, kw, sku);
        if (total <= 0) {
            return PageResult.empty();
        }
        List<SupplierReconcileDetailRow> rows = queryMapper.selectDetails(startOf(from), endOf(to),
                supplierId, kw, sku, size, (page - 1) * size);
        List<SupplierReconcileViews.DetailRow> records = new ArrayList<>(rows.size());
        for (SupplierReconcileDetailRow row : rows) {
            records.add(new SupplierReconcileViews.DetailRow(
                    row.itemId(), row.receiptNo(), row.receiptCreatedAt(), row.replenishNo(),
                    row.supplierId(), SupplierReconcileViews.nameOf(row.supplierId(), row.supplierName()),
                    row.skuId(), row.skuNo(), row.skuName(),
                    nz(row.arrivedQty()), nz(row.receivedQty()), nz(row.rejectedQty()),
                    nz(row.returnedQty()), pending(row.rejectedQty(), row.returnedQty()),
                    row.unitPrice(), row.receivedAmount(), row.rejectedAmount(), row.returnedAmount()));
        }
        return PageResult.of(total, records);
    }

    /**
     * 月结 CSV（供应商维度，一家一行）。
     *
     * <p>行数据直接复用 {@link #summary} 的供应商行——文件与页面同源，不可能出现「导出的数和页面不一样」。
     */
    public byte[] export(LocalDate from, LocalDate to, Long supplierId) {
        validateRange(from, to);
        assertSupplierExists(supplierId);
        long detailRows = queryMapper.countDetails(startOf(from), endOf(to), supplierId, null, null);
        if (detailRows > MAX_EXPORT_ROWS) {
            throw new BizException("明细超过 " + MAX_EXPORT_ROWS + " 行，请缩小统计区间后再导出");
        }
        List<SupplierReconcileViews.SupplierRow> rows = rowsOf(
                queryMapper.summarize(startOf(from), endOf(to), supplierId, null));
        Map<Long, String> codes = supplierCodes();
        List<List<String>> lines = new ArrayList<>();
        lines.add(List.of("supplierCode", "supplierName", "from", "to", "arrivedQty", "receivedQty",
                "rejectedQty", "returnedQty", "pendingReturnQty",
                "receivedAmount", "rejectedAmount", "returnedAmount",
                "receiptCount", "orderCount", "skuCount"));
        for (SupplierReconcileViews.SupplierRow row : rows) {
            String code = row.supplierId() == null ? "" : codes.getOrDefault(row.supplierId(), "");
            lines.add(List.of(code, nullToEmpty(row.supplierName()), from.toString(), to.toString(),
                    String.valueOf(nz(row.arrivedQty())), String.valueOf(nz(row.receivedQty())),
                    String.valueOf(nz(row.rejectedQty())), String.valueOf(nz(row.returnedQty())),
                    String.valueOf(nz(row.pendingReturnQty())),
                    // 缺价单元格留空（不写 0：0 元与「没维护成本价」是两件事）
                    money(row.receivedAmount()), money(row.rejectedAmount()), money(row.returnedAmount()),
                    String.valueOf(nz(row.receiptCount())),
                    String.valueOf(nz(row.orderCount())), String.valueOf(nz(row.skuCount()))));
        }
        return (CsvCodec.BOM + csvCodec.build(lines)).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 解析 {@code yyyy-MM-dd}（严格 ISO 日期）。
     *
     * <p>不用 Spring 的 {@code LocalDate} 参数绑定：类型转换失败会走兜底异常处理变成 HTTP 500
     * 「系统繁忙」，而这里要的是可读的中文业务错误「日期格式不正确」。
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

    // ---------- 内部 ----------

    /** 窗口左界：{@code from 00:00}。 */
    static LocalDateTime startOf(LocalDate from) {
        return from.atStartOfDay();
    }

    /** 窗口右界（开区间）：{@code to + 1 天 00:00}，保证 to 当天含在内。 */
    static LocalDateTime endOf(LocalDate to) {
        return to.plusDays(1).atStartOfDay();
    }

    static void validateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new BizException("日期格式不正确");
        }
        if (from.isAfter(to)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw new BizException("统计区间最多 " + MAX_DAYS + " 天");
        }
    }

    /**
     * 金额累加：{@code value} 为空表示「该组没有有价行」，跳过而不当 0；
     * 全部为空时合计仍为 {@code null}（「全区间无一行有价」与「合计 0 元」是两件事）。
     */
    static BigDecimal plus(BigDecimal sum, BigDecimal value) {
        if (value == null) {
            return sum;
        }
        return sum == null ? value : sum.add(value);
    }

    /** 待退 = 拒收 − 已退，钳到 0（坏数据不阻断看报表，也不会出负数）。 */
    static int pending(Integer rejected, Integer returned) {
        return Math.max(nz(rejected) - nz(returned), 0);
    }

    static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 供应商行（排序 + 待退现算 + 未指定归一）。 */
    List<SupplierReconcileViews.SupplierRow> rowsOf(List<SupplierReconcileRow> rows) {
        List<SupplierReconcileViews.SupplierRow> result = new ArrayList<>(rows.size());
        for (SupplierReconcileRow row : rows) {
            result.add(new SupplierReconcileViews.SupplierRow(
                    row.supplierId(), SupplierReconcileViews.nameOf(row.supplierId(), row.supplierName()),
                    nz(row.arrivedQty()), nz(row.receivedQty()), nz(row.rejectedQty()), nz(row.returnedQty()),
                    pending(row.rejectedQty(), row.returnedQty()),
                    nz(row.receiptCount()), nz(row.orderCount()), nz(row.skuCount()),
                    row.receivedAmount(), row.rejectedAmount(), row.returnedAmount(),
                    nz(row.missingCostCount())));
        }
        result.sort(ROW_ORDER);
        return result;
    }

    /** 全店合计：直接累加上面的供应商行，保证「合计 = 行求和」。 */
    SupplierReconcileViews.Quantities totalsOf(List<SupplierReconcileRow> rows) {
        int arrived = 0;
        int received = 0;
        int rejected = 0;
        int returned = 0;
        int receipts = 0;
        int orders = 0;
        int skus = 0;
        int missingCost = 0;
        // 金额只累加「有价」的行：缺价行不计入（也不当 0），其数量单独计数说明「这些没算进来」
        BigDecimal receivedAmount = null;
        BigDecimal rejectedAmount = null;
        BigDecimal returnedAmount = null;
        for (SupplierReconcileRow row : rows) {
            arrived += nz(row.arrivedQty());
            received += nz(row.receivedQty());
            rejected += nz(row.rejectedQty());
            returned += nz(row.returnedQty());
            receipts += nz(row.receiptCount());
            orders += nz(row.orderCount());
            skus += nz(row.skuCount());
            missingCost += nz(row.missingCostCount());
            receivedAmount = plus(receivedAmount, row.receivedAmount());
            rejectedAmount = plus(rejectedAmount, row.rejectedAmount());
            returnedAmount = plus(returnedAmount, row.returnedAmount());
        }
        return new SupplierReconcileViews.Quantities(arrived, received, rejected, returned,
                Math.max(rejected - returned, 0), receipts, orders, skus,
                receivedAmount, rejectedAmount, returnedAmount, missingCost);
    }

    private void assertSupplierExists(Long supplierId) {
        if (supplierId == null || supplierId == UNSPECIFIED_ID) {
            return;
        }
        if (queryMapper.countSupplier(supplierId) <= 0) {
            throw new BizException("供应商不存在：" + supplierId);
        }
    }

    private Map<Long, String> supplierCodes() {
        List<SupplierCodeRow> rows = queryMapper.selectSupplierCodes();
        Map<Long, String> codes = new HashMap<>(rows.size() * 2);
        for (SupplierCodeRow row : rows) {
            if (row.id() != null && row.code() != null && !row.code().isBlank()) {
                codes.put(row.id(), row.code());
            }
        }
        return codes;
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String kw = keyword.trim();
        if (kw.length() > MAX_KEYWORD) {
            throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
        }
        return kw;
    }

    /** SKU 编码精确筛：与商品编码同口径，trim 转大写（M44）。 */
    private static String normalizeSkuNo(String skuNo) {
        if (skuNo == null || skuNo.isBlank()) {
            return null;
        }
        return skuNo.trim().toUpperCase(Locale.ROOT);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 金额单元格：空值留空，其余按 2 位小数输出（与页面展示同口径）。 */
    private static String money(BigDecimal value) {
        return value == null ? "" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
