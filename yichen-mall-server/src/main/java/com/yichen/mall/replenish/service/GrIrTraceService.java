package com.yichen.mall.replenish.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.GrIrTraceViews;
import com.yichen.mall.replenish.mapper.GrIrTraceRow;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GR/IR 差额溯源（M83）：把「已入库未开票」这一个汇总数字拆到逐到货单。
 *
 * <p>三条纪律：
 * <ol>
 *   <li><b>口径只写一遍</b>：SQL 只给原始数（应付、净开票、已红冲、票数、缺价行数），
 *       未开票 / 超开票 / 状态 / 账龄全部调 {@link GrIrTraceViews} 的静态算式；</li>
 *   <li><b>合计 = 行求和</b>：只有一条 SQL（全量行），汇总与供应商小计都是 Java 累加，
 *       所以不存「汇总和明细对不上」的可能（同 M60 纪律）；</li>
 *   <li><b>金额是派生、不是快照</b>：改了成本价、红冲了票、作废了票，这里立刻反映，
 *       与 M79 的付款上限、M77 的可开票清单同一套数（都走 M82 的净额 {@code INVOICE_JOIN}）。</li>
 * </ol>
 *
 * <p>与 M77 的可开票清单（{@code /open-receipts}）分工：清单只列「还能开票」的单（未开满），
 * 本视图列<b>窗口内全部</b>到货单——已开满、超开、缺价都在，是给对账用的，两者不合并。
 */
@Service
public class GrIrTraceService {

    /** 全量行上限：超过就让人收窄区间（同 M60 导出纪律，避免一次拖几万行进内存）。 */
    static final int MAX_ROWS = 20000;
    /** 明细端点默认条数。 */
    static final int DEFAULT_LIMIT = 500;
    /** 明细端点上限。 */
    static final int MAX_LIMIT = 2000;
    /** 关键词上限（与项目其它列表一致）。 */
    private static final int KEYWORD_MAX = 32;

    private final PurchaseInvoiceQueryMapper queryMapper;
    private final CsvCodec csvCodec;

    public GrIrTraceService(PurchaseInvoiceQueryMapper queryMapper, CsvCodec csvCodec) {
        this.queryMapper = queryMapper;
        this.csvCodec = csvCodec;
    }

    /** 汇总：五金额 + 五计数 + 账龄四档 + 逐供应商小计。 */
    public GrIrTraceViews.Summary summary(Long supplierId, String from, String to, String keyword) {
        return summarize(lines(from, to, supplierId, keyword), from, to);
    }

    /** 明细：先按 status 过滤（status 是派生值，只能在 Java 侧筛），再截 limit。 */
    public GrIrTraceViews.Rows rows(Long supplierId, Integer status, String from, String to, String keyword,
                                    Integer limit) {
        List<GrIrTraceViews.Row> all = lines(from, to, supplierId, keyword);
        int st = normalizeStatus(status);
        List<GrIrTraceViews.Row> filtered = st < 0 ? all : all.stream().filter(r -> r.status() == st).toList();
        int size = normalizeLimit(limit);
        boolean truncated = filtered.size() > size;
        return new GrIrTraceViews.Rows(truncated ? filtered.subList(0, size) : filtered, filtered.size(), truncated);
    }

    /** 导出 CSV 12 列（缺价单的金额写空串，不写 0.00）。 */
    public byte[] export(Long supplierId, Integer status, String from, String to, String keyword) {
        GrIrTraceViews.Rows rows = rows(supplierId, status, from, to, keyword, MAX_LIMIT);
        List<List<String>> out = new ArrayList<>();
        out.add(List.of("receiptNo", "arrivedAt", "supplierName", "payableAmount", "invoicedAmount", "openAmount",
                "overAmount", "invoiceCount", "redAmount", "ageDays", "status", "statusLabel"));
        for (GrIrTraceViews.Row row : rows.rows()) {
            List<String> line = new ArrayList<>();
            line.add(nullToEmpty(row.receiptNo()));
            line.add(row.arrivedAt() == null ? "" : row.arrivedAt().toLocalDate().toString());
            line.add(nullToEmpty(row.supplierName()));
            line.add(amount(row.payableAmount()));
            line.add(amount(row.invoicedAmount()));
            line.add(amount(row.openAmount()));
            line.add(amount(row.overAmount()));
            line.add(String.valueOf(row.invoiceCount()));
            line.add(amount(row.redAmount()));
            line.add(String.valueOf(row.ageDays()));
            line.add(String.valueOf(row.status()));
            line.add(row.statusLabel());
            out.add(line);
        }
        return (CsvCodec.BOM + csvCodec.build(out)).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 内部 ----------

    /** 全量逐到货单行（三个端点共用）：日期解析、区间校验、关键词归一、行数闸门都在这里。 */
    List<GrIrTraceViews.Row> lines(String from, String to, Long supplierId, String keyword) {
        LocalDate start = PurchaseInvoiceService.parseDate(from);
        LocalDate end = PurchaseInvoiceService.parseDate(to);
        if (start != null && end != null && start.isAfter(end)) {
            throw new BizException("起始日期不能晚于结束日期");
        }
        String kw = normalizeKeyword(keyword);
        List<GrIrTraceRow> rows = queryMapper.selectGrIrRows(startOf(start), endOf(end), supplierId, kw);
        if (rows.size() > MAX_ROWS) {
            throw new BizException("到货单过多，请收窄区间或指定供应商");
        }
        LocalDate today = LocalDate.now();
        List<GrIrTraceViews.Row> lines = new ArrayList<>(rows.size());
        for (GrIrTraceRow row : rows) {
            lines.add(toRow(row, today));
        }
        return lines;
    }

    /** 静态算式都在 {@link GrIrTraceViews}，这里只搬运（口径唯一）。 */
    private GrIrTraceViews.Row toRow(GrIrTraceRow row, LocalDate today) {
        BigDecimal payable = row.payableAmount() == null ? null
                : row.payableAmount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal invoiced = row.invoicedAmount() == null ? BigDecimal.ZERO
                : row.invoicedAmount().setScale(2, RoundingMode.HALF_UP);
        int status = GrIrTraceViews.statusOf(payable, invoiced, row.missingCostRows());
        return new GrIrTraceViews.Row(row.receiptId(), row.receiptNo(), row.arrivedAt(), row.supplierId(),
                row.supplierName(), payable, payable == null ? null : invoiced,
                GrIrTraceViews.coveredOf(payable, invoiced), GrIrTraceViews.openOf(payable, invoiced),
                GrIrTraceViews.overOf(payable, invoiced), row.invoiceCount(),
                row.redAmount() == null ? money(BigDecimal.ZERO) : row.redAmount().setScale(2, RoundingMode.HALF_UP),
                GrIrTraceViews.ageDaysOf(row.arrivedAt(), today), status,
                GrIrTraceViews.statusLabelOf(status));
    }

    /** 汇总与供应商小计：全部由行累加，所以「合计 = 行求和」天然成立。 */
    private GrIrTraceViews.Summary summarize(List<GrIrTraceViews.Row> lines, String from, String to) {
        BigDecimal payable = money(BigDecimal.ZERO);
        BigDecimal invoiced = money(BigDecimal.ZERO);
        BigDecimal covered = money(BigDecimal.ZERO);
        BigDecimal open = money(BigDecimal.ZERO);
        BigDecimal over = money(BigDecimal.ZERO);
        int openCount = 0;
        int partialCount = 0;
        int fullCount = 0;
        int overCount = 0;
        int pendingCount = 0;
        BigDecimal d0to30 = money(BigDecimal.ZERO);
        BigDecimal d31to60 = money(BigDecimal.ZERO);
        BigDecimal d61to90 = money(BigDecimal.ZERO);
        BigDecimal d90plus = money(BigDecimal.ZERO);
        Map<Long, SupplierAcc> suppliers = new LinkedHashMap<>();
        for (GrIrTraceViews.Row row : lines) {
            payable = payable.add(nz(row.payableAmount()));
            invoiced = invoiced.add(nz(row.invoicedAmount()));
            covered = covered.add(nz(row.coveredAmount()));
            open = open.add(nz(row.openAmount()));
            over = over.add(nz(row.overAmount()));
            switch (row.status()) {
                case GrIrTraceViews.STATUS_UNINVOICED -> openCount++;
                case GrIrTraceViews.STATUS_PARTIAL -> partialCount++;
                case GrIrTraceViews.STATUS_FULL -> fullCount++;
                case GrIrTraceViews.STATUS_OVER -> overCount++;
                default -> pendingCount++;
            }
            int age = row.ageDays();
            BigDecimal openAmount = nz(row.openAmount());
            if (openAmount.signum() > 0) {
                if (age <= 30) {
                    d0to30 = d0to30.add(openAmount);
                } else if (age <= 60) {
                    d31to60 = d31to60.add(openAmount);
                } else if (age <= 90) {
                    d61to90 = d61to90.add(openAmount);
                } else {
                    d90plus = d90plus.add(openAmount);
                }
            }
            SupplierAcc acc = suppliers.computeIfAbsent(row.supplierId(), key -> new SupplierAcc(row));
            acc.add(row);
        }
        List<GrIrTraceViews.SupplierLine> lines2 = new ArrayList<>();
        for (SupplierAcc acc : suppliers.values()) {
            lines2.add(acc.toLine());
        }
        lines2.sort((a, b) -> {
            if ((a.supplierId() == null) != (b.supplierId() == null)) {
                return a.supplierId() == null ? 1 : -1;
            }
            int cmp = b.openAmount().compareTo(a.openAmount());
            if (cmp != 0) {
                return cmp;
            }
            cmp = b.overAmount().compareTo(a.overAmount());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(b.receiptCount(), a.receiptCount());
            if (cmp != 0) {
                return cmp;
            }
            return Long.compare(a.supplierId() == null ? Long.MAX_VALUE : a.supplierId(),
                    b.supplierId() == null ? Long.MAX_VALUE : b.supplierId());
        });
        GrIrTraceViews.Aging aging = new GrIrTraceViews.Aging(money(d0to30), money(d31to60), money(d61to90),
                money(d90plus), money(d31to60.add(d61to90).add(d90plus)));
        return new GrIrTraceViews.Summary(blankToNull(from), blankToNull(to), money(payable), money(invoiced),
                money(covered), money(open), money(over), lines.size(), openCount, partialCount, fullCount,
                overCount, pendingCount, aging, lines2);
    }

    /** 供应商累加器（避免在循环里反复取 Map）。 */
    private static final class SupplierAcc {
        private final Long supplierId;
        private final String name;
        private BigDecimal payable = BigDecimal.ZERO;
        private BigDecimal invoiced = BigDecimal.ZERO;
        private BigDecimal open = BigDecimal.ZERO;
        private BigDecimal over = BigDecimal.ZERO;
        private BigDecimal over30 = BigDecimal.ZERO;
        private int receiptCount;
        private int pendingCostCount;

        SupplierAcc(GrIrTraceViews.Row row) {
            this.supplierId = row.supplierId();
            // 未指定供应商是一等分组（同 M60）：名称固定，不看历史脏数据里残留的 supplier_name
            this.name = row.supplierId() == null || row.supplierName() == null || row.supplierName().isBlank()
                    ? "未指定供应商" : row.supplierName();
        }

        void add(GrIrTraceViews.Row row) {
            payable = payable.add(nz(row.payableAmount()));
            invoiced = invoiced.add(nz(row.invoicedAmount()));
            open = open.add(nz(row.openAmount()));
            over = over.add(nz(row.overAmount()));
            if (row.ageDays() > 30) {
                over30 = over30.add(nz(row.openAmount()));
            }
            receiptCount++;
            if (row.status() == GrIrTraceViews.STATUS_PENDING_COST) {
                pendingCostCount++;
            }
        }

        GrIrTraceViews.SupplierLine toLine() {
            return new GrIrTraceViews.SupplierLine(supplierId, name, money(payable), money(invoiced), money(open),
                    money(over), receiptCount, pendingCostCount, money(over30));
        }
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String amount(BigDecimal value) {
        return value == null ? "" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 关键词：trim、≤32 字、空转 null（同项目其它列表）。 */
    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String kw = keyword.trim();
        if (kw.length() > KEYWORD_MAX) {
            throw new BizException("关键词最长 " + KEYWORD_MAX + " 个字符");
        }
        return kw;
    }

    /** status 越界按「不筛」处理（同项目「未知排序键回落默认」的做法）。 */
    private static int normalizeStatus(Integer status) {
        if (status == null || status < GrIrTraceViews.STATUS_UNINVOICED
                || status > GrIrTraceViews.STATUS_PENDING_COST) {
            return -1;
        }
        return status;
    }

    private static int normalizeLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    /** 区间下界：不限时用 1970（到货时间不可能早于它）。 */
    private static LocalDateTime startOf(LocalDate start) {
        return start == null ? LocalDateTime.of(1970, 1, 1, 0, 0) : start.atStartOfDay();
    }

    /** 区间上界：左闭右开，{@code to} 当天含（+1 天 00:00）；不限时用 9999。 */
    private static LocalDateTime endOf(LocalDate end) {
        return end == null ? LocalDateTime.of(9999, 12, 31, 0, 0)
                : end.plusDays(1).atStartOfDay();
    }

}
