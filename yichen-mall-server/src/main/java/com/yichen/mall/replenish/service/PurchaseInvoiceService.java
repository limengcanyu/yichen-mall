package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.PurchaseInvoiceRequests;
import com.yichen.mall.replenish.dto.PurchaseInvoiceViews;
import com.yichen.mall.replenish.entity.PurchaseInvoice;
import com.yichen.mall.replenish.entity.PurchaseInvoiceItem;
import com.yichen.mall.replenish.entity.PurchaseInvoiceRed;
import com.yichen.mall.replenish.entity.PurchaseInvoiceRedItem;
import com.yichen.mall.replenish.mapper.InvoicePaidRow;
import com.yichen.mall.replenish.mapper.InvoiceRedRow;
import com.yichen.mall.replenish.mapper.InvoiceSummaryRow;
import com.yichen.mall.replenish.mapper.OpenReceiptRow;
import com.yichen.mall.replenish.mapper.OpenReceiptTotalsRow;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PaymentPairRow;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceItemMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceQueryMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceRedMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceRedItemMapper;
import com.yichen.mall.replenish.mapper.PurchaseInvoiceRedRow;
import com.yichen.mall.replenish.mapper.PurchaseRedSummaryRow;
import com.yichen.mall.replenish.mapper.ReceiptAmountRow;
import com.yichen.mall.replenish.mapper.RedItemRow;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 采购发票登记与三单匹配（M77）。
 *
 * <p>发票<b>只回答「供应商开了多少票」</b>，是独立维度：
 * <ul>
 *   <li>不参与应付金额算式——应付永远是 M61 的「入库件数 × 下单快照成本价」现算；</li>
 *   <li>不改付款——M71 的付款仍按到货单冲销，开票与否不影响已付/未付；</li>
 *   <li>发票金额是<b>快照</b>：之后改 SKU 成本价、补到货金额都不回刷历史发票。</li>
 * </ul>
 *
 * <p>六条硬规则：
 * <ol>
 *   <li><b>一张发票只对一家供应商</b>：明细里每张到货单都要属于它，未指定供应商的到货单不能开票；</li>
 *   <li><b>逐单开票、不得超待开票额</b>：待开票额 = 入库金额 − 该单其它有效发票已开，允许 {@code invoice-tolerance} 容差；</li>
 *   <li><b>金额待补的到货单禁止开票</b>：入库有行缺成本价，开多少都是猜的；</li>
 *   <li><b>金额服务端重算</b>：不含税 = Σ 明细，税额 = 不含税 × 税率 / 100（2 位 HALF_UP），价税合计 = 两者相加；</li>
 *   <li><b>同供应商同号有效票不重复</b>：作废后可重登同号（只认 {@code status = 1}）；</li>
 *   <li><b>作废只置状态</b>：{@code 1 → 2} 条件更新、明细不动，待开票额随过滤自动回落，重复作废幂等。</li>
 * </ol>
 *
 * <p>并发：登记在事务内先按到货单预检、插入后再查一次累计开票额，
 * 两笔同时开同一张单时后者整单回滚报「已超出待开票额」，不引入锁表与幂等键（同 M71）。
 */
@Service
public class PurchaseInvoiceService {

    /** 税率只收这四档（千分位口径不做，中小采购够用）。 */
    private static final List<BigDecimal> TAX_RATES = List.of(
            new BigDecimal("0"), new BigDecimal("6"), new BigDecimal("9"), new BigDecimal("13"));

    private static final int MAX_ITEMS = 50;
    private static final int MAX_INVOICE_NO = 32;
    private static final int MAX_KEYWORD = 32;
    private static final int MAX_REMARK = 255;
    private static final int MAX_VOID_REASON = 100;
    private static final int MAX_OPEN_RECEIPTS = 200;
    /** 选票清单上限（M80）：一次付款最多冲 50 行，200 条够勾。 */
    private static final int MAX_PAYMENT_OPTIONS = 200;
    private static final long EXPORT_LIMIT = 5000;
    private static final long DEFAULT_PAGE_SIZE = 20;

    private final PurchaseInvoiceMapper invoiceMapper;
    private final PurchaseInvoiceItemMapper itemMapper;
    /** 红冲单（M82）：只做审计读写，额度锚在明细行的 {@code red_amount}。 */
    private final PurchaseInvoiceRedMapper redMapper;
    private final PurchaseInvoiceRedItemMapper redItemMapper;
    private final PurchaseInvoiceQueryMapper queryMapper;
    private final PayableQueryMapper payableMapper;
    private final CsvCodec csvCodec;

    /** 开票容差：允许累计开票比入库金额多这么多（默认 1 分，抹平四舍五入与运费分摊差）。 */
    private final BigDecimal tolerance;

    public PurchaseInvoiceService(PurchaseInvoiceMapper invoiceMapper, PurchaseInvoiceItemMapper itemMapper,
                                  PurchaseInvoiceRedMapper redMapper,
                                  PurchaseInvoiceRedItemMapper redItemMapper,
                                  PurchaseInvoiceQueryMapper queryMapper, PayableQueryMapper payableMapper,
                                  CsvCodec csvCodec,
                                  @Value("${yichen.mall.purchase.invoice-tolerance:0.01}") BigDecimal tolerance) {
        this.invoiceMapper = invoiceMapper;
        this.itemMapper = itemMapper;
        this.redMapper = redMapper;
        this.redItemMapper = redItemMapper;
        this.queryMapper = queryMapper;
        this.payableMapper = payableMapper;
        this.csvCodec = csvCodec;
        this.tolerance = tolerance == null ? new BigDecimal("0.01") : tolerance;
    }

    // ---------- 查询 ----------

    /** 发票台账分页：按开票日期倒序（同日按登记时间倒序），含已作废（状态列区分）。 */
    public PageResult<PurchaseInvoiceViews.Row> list(Long supplierId, Integer status, String from, String to,
                                                     String keyword, long pageNo, long pageSize) {
        LocalDate start = parseDate(from);
        LocalDate end = parseDate(to);
        requireRange(start, end);
        String kw = normalizeKeyword(keyword);
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE);
        LambdaQueryWrapper<PurchaseInvoice> wrapper = wrap(supplierId, st, start, end, kw)
                .orderByDesc(PurchaseInvoice::getInvoiceDate)
                .orderByDesc(PurchaseInvoice::getId);
        Page<PurchaseInvoice> page = invoiceMapper.selectPage(new Page<>(pn, ps), wrapper);
        Map<Long, BigDecimal> paid = paidOf(page.getRecords().stream().map(PurchaseInvoice::getId).toList());
        Map<Long, BigDecimal> red = redOf(page.getRecords().stream().map(PurchaseInvoice::getId).toList());
        List<PurchaseInvoiceViews.Row> records = new ArrayList<>();
        for (PurchaseInvoice invoice : page.getRecords()) {
            records.add(toRow(invoice, paid.get(invoice.getId()), red.get(invoice.getId())));
        }
        return PageResult.of(page.getTotal(), records);
    }

    /**
     * 台账汇总：区间内有效发票的三个金额与张数，加上<b>全量</b>待开票口径与价差。
     *
     * <p>待开票额不受 {@code from/to} 限制——它是「此刻还能开多少票」的存量，
     * 跟着区间变会让「待开票」这个数失去意义。
     */
    public PurchaseInvoiceViews.Summary summary(String from, String to) {
        LocalDate start = parseDate(from);
        LocalDate end = parseDate(to);
        if (start == null) {
            start = LocalDate.now().withDayOfMonth(1);
        }
        if (end == null) {
            end = LocalDate.now();
        }
        requireRange(start, end);
        InvoiceSummaryRow row = queryMapper.selectSummary(start, end);
        long receiptCount = queryMapper.selectReceiptCount(start, end);
        OpenReceiptTotalsRow open = queryMapper.openReceiptTotals(null, null);
        long diffReceipts = queryMapper.countDiffReceipts(null);
        BigDecimal diffAmount = queryMapper.sumDiffAmount(null);
        PurchaseRedSummaryRow red = queryMapper.selectRedSummary(start, end);
        // 区间内没有红冲时聚合行可能为空，按 0 兜底
        long redCount = red == null ? 0L : red.redCount();
        BigDecimal redAmount = red == null || red.redAmount() == null
                ? BigDecimal.ZERO : scale(red.redAmount());
        BigDecimal amount = scale(row.amount());
        return new PurchaseInvoiceViews.Summary(
                row.invoiceCount(), amount, scale(row.taxAmount()), scale(row.totalAmount()),
                receiptCount, open.receiptCount(), scale(open.openAmount()), open.pendingCostCount(),
                diffReceipts, scale(diffAmount), redCount, redAmount,
                PurchaseInvoiceViews.netAmountOf(amount, redAmount));
    }

    /** 发票详情：头 + 明细（带各单开票前待开与累计价差）。 */
    public PurchaseInvoiceViews.Detail detail(Long id) {
        PurchaseInvoice invoice = requireInvoice(id);
        List<PurchaseInvoiceItem> items = itemMapper.selectList(new LambdaQueryWrapper<PurchaseInvoiceItem>()
                .eq(PurchaseInvoiceItem::getInvoiceId, id)
                .orderByAsc(PurchaseInvoiceItem::getSortNo)
                .orderByAsc(PurchaseInvoiceItem::getId));
        Map<Long, ReceiptAmountRow> amounts = receiptAmountsOf(items.stream()
                .map(PurchaseInvoiceItem::getReceiptId).toList());
        // 票对已付（M80）：一次取回本票在各到货单上的付款，供详情逐行展示
        Map<Long, BigDecimal> pairPaid = new LinkedHashMap<>();
        if (!items.isEmpty()) {
            for (PaymentPairRow pair : queryMapper.selectPaymentPairs(List.of(id),
                    items.stream().map(PurchaseInvoiceItem::getReceiptId).toList())) {
                pairPaid.put(pair.receiptId(), scale(pair.pairPaidAmount()));
            }
        }
        List<PurchaseInvoiceViews.Line> lines = new ArrayList<>();
        BigDecimal redTotal = BigDecimal.ZERO;
        for (PurchaseInvoiceItem item : items) {
            ReceiptAmountRow amount = amounts.get(item.getReceiptId());
            BigDecimal invoiceAmount = scale(item.getInvoiceAmount());
            BigDecimal payable = amount == null ? null : amount.payableAmount();
            BigDecimal invoiced = amount == null ? null : scale(amount.invoicedAmount());
            BigDecimal openBefore = payable == null ? null
                    : scale(payable.subtract(invoiced.subtract(invoiceAmount)));
            BigDecimal diffAfter = payable == null ? null : scale(invoiced.subtract(payable));
            BigDecimal redAmount = scale(item.getRedAmount() == null ? BigDecimal.ZERO : item.getRedAmount());
            redTotal = redTotal.add(redAmount);
            lines.add(new PurchaseInvoiceViews.Line(item.getId(), item.getReceiptId(), item.getReceiptNo(),
                    invoiceAmount, payable == null ? null : scale(payable), invoiced, openBefore, diffAfter,
                    pairPaid.getOrDefault(item.getReceiptId(), BigDecimal.ZERO), redAmount,
                    PurchaseInvoiceViews.netAmountOf(invoiceAmount, redAmount)));
        }
        BigDecimal red = scale(redTotal);
        return new PurchaseInvoiceViews.Detail(toRow(invoice, paidOf(List.of(id)).get(id), red), lines,
                invoice.getVoidedAt(), invoice.getVoidReason(), invoice.getVoidedBy(),
                redsOf(id), PurchaseInvoiceViews.netAmountOf(invoice.getAmount(), red));
    }

    /** 可开票到货单：按到货时间升序（先到的先开），金额待补的不进清单。 */
    public PurchaseInvoiceViews.OpenReceipts openReceipts(Long supplierId, String keyword, Integer limit) {
        String kw = normalizeKeyword(keyword);
        int size = limit == null ? 50 : Math.min(Math.max(limit, 1), MAX_OPEN_RECEIPTS);
        List<OpenReceiptRow> rows = queryMapper.selectOpenReceipts(supplierId, kw, size);
        OpenReceiptTotalsRow totals = queryMapper.openReceiptTotals(supplierId, kw);
        List<PurchaseInvoiceViews.OpenReceipt> records = new ArrayList<>();
        for (OpenReceiptRow row : rows) {
            records.add(new PurchaseInvoiceViews.OpenReceipt(row.receiptId(), row.receiptNo(), row.arrivedAt(),
                    row.supplierId(), row.supplierName(), scale(row.payableAmount()),
                    scale(row.invoicedAmount()), scale(row.openAmount())));
        }
        return new PurchaseInvoiceViews.OpenReceipts(
                new PurchaseInvoiceViews.OpenReceiptTotals(totals.receiptCount(), scale(totals.openAmount()),
                        totals.pendingCostCount()),
                records);
    }

    // ---------- 写 ----------

    /** 登记发票：多张到货单一次开（同一供应商）。 */
    @Transactional(rollbackFor = Exception.class)
    public PurchaseInvoiceViews.CreateResult create(PurchaseInvoiceRequests.Create request, String operator) {
        SupplierBriefRow supplier = payableMapper.selectSupplierBrief(request.supplierId());
        if (supplier == null) {
            throw new BizException("供应商不存在，请刷新后重试");
        }
        String invoiceNo = request.invoiceNo() == null ? "" : request.invoiceNo().trim();
        if (invoiceNo.isEmpty()) {
            throw new BizException("发票号不能为空");
        }
        if (invoiceNo.length() > MAX_INVOICE_NO) {
            throw new BizException("发票号最多 " + MAX_INVOICE_NO + " 字");
        }
        if (queryMapper.countActiveInvoiceNo(supplier.id(), invoiceNo, null) > 0) {
            throw new BizException("发票号「" + invoiceNo + "」在供应商「" + supplier.name() + "」下已登记过");
        }
        LocalDate invoiceDate = request.invoiceDate();
        if (invoiceDate.isAfter(LocalDate.now())) {
            throw new BizException("开票日期不能晚于今天");
        }
        BigDecimal rate = requireTaxRate(request.taxRate());
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }

        List<PurchaseInvoiceRequests.Item> lines = normalizeItems(request.items());
        List<Long> receiptIds = lines.stream().map(PurchaseInvoiceRequests.Item::receiptId).toList();
        Map<Long, ReceiptAmountRow> amounts = receiptAmountsOf(receiptIds);
        BigDecimal total = BigDecimal.ZERO;
        Map<Long, BigDecimal> payableOf = new LinkedHashMap<>();
        List<String> receiptNos = new ArrayList<>();
        for (PurchaseInvoiceRequests.Item line : lines) {
            ReceiptAmountRow row = amounts.get(line.receiptId());
            if (row == null) {
                throw new BizException("到货单不存在或已删除：" + line.receiptId());
            }
            if (row.supplierId() == null) {
                throw new BizException("「" + row.receiptNo() + "」这张到货单没指定供应商，无法开票");
            }
            if (!row.supplierId().equals(supplier.id())) {
                throw new BizException("「" + row.receiptNo() + "」不属于供应商「" + supplier.name() + "」");
            }
            if (row.payableAmount() == null) {
                throw new BizException("「" + row.receiptNo() + "」有 " + Math.max(row.missingCostRows(), 1)
                        + " 行缺成本价，金额待补，无法开票");
            }
            BigDecimal payable = scale(row.payableAmount());
            BigDecimal invoiced = scale(row.invoicedAmount());
            BigDecimal open = payable.subtract(invoiced).max(BigDecimal.ZERO);
            BigDecimal amount = scale(line.amount());
            if (amount.signum() <= 0) {
                throw new BizException("「" + row.receiptNo() + "」本次开票金额必须大于 0");
            }
            if (amount.compareTo(open.add(tolerance)) > 0) {
                throw new BizException("「" + row.receiptNo() + "」待开票 " + money(open) + " 元，本次 "
                        + money(amount) + " 元");
            }
            total = total.add(amount);
            payableOf.put(row.receiptId(), payable);
            receiptNos.add(row.receiptNo());
        }

        BigDecimal amount = scale(total);
        BigDecimal taxAmount = taxOf(amount, rate);
        PurchaseInvoice invoice = new PurchaseInvoice();
        invoice.setInvoiceNo(invoiceNo);
        invoice.setSupplierId(supplier.id());
        invoice.setSupplierName(supplier.name());
        invoice.setInvoiceDate(invoiceDate);
        invoice.setAmount(amount);
        invoice.setTaxRate(rate);
        invoice.setTaxAmount(taxAmount);
        invoice.setTotalAmount(scale(amount.add(taxAmount)));
        invoice.setItemCount(lines.size());
        invoice.setStatus(PurchaseInvoice.ACTIVE);
        invoice.setCreatedBy(operator);
        invoice.setRemark(remark);
        invoice.setTenantId(TenantContext.getTenantId());
        invoiceMapper.insert(invoice);

        int index = 0;
        for (PurchaseInvoiceRequests.Item line : lines) {
            PurchaseInvoiceItem item = new PurchaseInvoiceItem();
            item.setInvoiceId(invoice.getId());
            item.setReceiptId(line.receiptId());
            item.setReceiptNo(receiptNos.get(index));
            item.setInvoiceAmount(scale(line.amount()));
            item.setSortNo(++index);
            item.setTenantId(TenantContext.getTenantId());
            itemMapper.insert(item);
        }

        // 二次校验：并发下两笔同时开同一张到货单，这里能看见对手已落库的金额
        Map<Long, ReceiptAmountRow> after = receiptAmountsOf(receiptIds);
        for (Map.Entry<Long, BigDecimal> entry : payableOf.entrySet()) {
            ReceiptAmountRow now = after.get(entry.getKey());
            if (now != null && now.invoicedAmount() != null
                    && now.invoicedAmount().compareTo(entry.getValue().add(tolerance)) > 0) {
                throw new BizException("开票失败：有到货单已超出待开票额（可能刚被他人开票），请刷新后重试");
            }
        }

        return new PurchaseInvoiceViews.CreateResult(invoice.getId(), invoiceNo, amount, taxAmount,
                invoice.getTotalAmount(), lines.size());
    }

    /** 作废发票：{@code 1 → 2} 条件更新；重复作废幂等返回详情。 */
    @Transactional(rollbackFor = Exception.class)
    public PurchaseInvoiceViews.Detail voidInvoice(Long id, PurchaseInvoiceRequests.Void request, String operator) {
        PurchaseInvoice existing = requireInvoice(id);
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty()) {
            throw new BizException("请填写作废原因");
        }
        if (reason.length() > MAX_VOID_REASON) {
            throw new BizException("作废原因最多 " + MAX_VOID_REASON + " 字");
        }
        if (existing.getStatus() != null && existing.getStatus() == PurchaseInvoice.VOIDED) {
            return detail(id);
        }
        int rows = invoiceMapper.update(null, new LambdaUpdateWrapper<PurchaseInvoice>()
                .eq(PurchaseInvoice::getId, id)
                .eq(PurchaseInvoice::getStatus, PurchaseInvoice.ACTIVE)
                .set(PurchaseInvoice::getStatus, PurchaseInvoice.VOIDED)
                .set(PurchaseInvoice::getVoidedAt, LocalDateTime.now())
                .set(PurchaseInvoice::getVoidedBy, operator)
                .set(PurchaseInvoice::getVoidReason, reason));
        PurchaseInvoice latest = invoiceMapper.selectById(id);
        if (rows == 0 && (latest == null || latest.getStatus() == null
                || latest.getStatus() != PurchaseInvoice.VOIDED)) {
            throw new BizException("作废失败，请刷新后重试");
        }
        return detail(id);
    }

    // ---------- 红冲（M82） ----------

    /**
     * 登记红字发票（M82）：逐行冲减蓝字明细的「已开票额」。
     *
     * <p>四道硬约束：
     * <ol>
     *   <li><b>逐行红冲</b>：每行必须指定蓝字明细行 {@code invoiceItemId}，行额 ≤ 该行可红冲额（{@code 开票额 − 已红冲}），
     *       不按比例摊分到各到货单（见设计 §2.1）；</li>
     *   <li><b>头金额按行重算</b>：明细合计必须等于传入的 {@code amount}，否则直接拒；</li>
     *   <li><b>只冲有效票</b>：已作废票额度已全额释放，再冲会让净额变负；</li>
     *   <li><b>不改票面与状态</b>：只累加明细 {@code red_amount} 并写一张红冲单（审计），票面是开票事实。</li>
     * </ol>
     *
     * <p>并发：逐行 {@code addRedAmount} 是条件 UPDATE（{@code red_amount + amount <= invoice_amount}），
     * 影响行数 0 即表示额度被抢，整单回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public PurchaseInvoiceViews.Detail red(Long id, PurchaseInvoiceRequests.Red request, String operator) {
        PurchaseInvoice invoice = requireInvoice(id);
        int status = invoice.getStatus() == null ? PurchaseInvoice.ACTIVE : invoice.getStatus();
        if (status != PurchaseInvoice.ACTIVE) {
            throw new BizException("只有有效发票可以登记红冲（已作废的票额度已全额释放）");
        }
        List<PurchaseInvoiceRequests.RedItem> lines = request.items() == null ? List.of() : request.items();
        List<PurchaseInvoiceItem> items = itemMapper.selectByInvoice(id);
        Map<Long, PurchaseInvoiceItem> byId = new LinkedHashMap<>();
        for (PurchaseInvoiceItem item : items) {
            byId.put(item.getId(), item);
        }
        BigDecimal total = BigDecimal.ZERO;
        List<BigDecimal> amounts = new ArrayList<>();
        List<PurchaseInvoiceItem> targets = new ArrayList<>();
        List<Long> seen = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            PurchaseInvoiceRequests.RedItem line = lines.get(i);
            String at = "第 " + (i + 1) + " 行：";
            PurchaseInvoiceItem item = byId.get(line.invoiceItemId());
            if (item == null) {
                throw new BizException(at + "该明细行不属于这张发票");
            }
            if (seen.contains(item.getId())) {
                throw new BizException(at + "「" + item.getReceiptNo() + "」重复出现，同一行只能冲一次");
            }
            seen.add(item.getId());
            BigDecimal amount = scale(line.amount());
            if (amount == null || amount.signum() <= 0) {
                throw new BizException(at + "红冲额必须大于 0");
            }
            BigDecimal cap = PurchaseInvoiceViews.netAmountOf(item.getInvoiceAmount(), item.getRedAmount());
            if (amount.compareTo(cap) > 0) {
                throw new BizException(at + "「" + item.getReceiptNo() + "」还可冲 " + money(cap)
                        + " 元，本次 " + money(amount) + " 元超出");
            }
            total = total.add(amount);
            amounts.add(amount);
            targets.add(item);
        }
        if (targets.isEmpty()) {
            throw new BizException("请至少填写一行红冲明细");
        }
        BigDecimal headAmount = scale(request.amount());
        if (headAmount == null || headAmount.compareTo(scale(total)) != 0) {
            throw new BizException("红冲金额与明细合计不一致：明细合计 " + money(scale(total))
                    + " 元，请重新核对");
        }
        String redInvoiceNo = request.redInvoiceNo() == null ? "" : request.redInvoiceNo().trim();
        if (redInvoiceNo.length() < 2 || redInvoiceNo.length() > 64) {
            throw new BizException("红字发票号 2~64 字");
        }
        if (redMapper.countRedInvoiceNo(invoice.getSupplierId(), redInvoiceNo, null) > 0) {
            throw new BizException("该供应商已有同号红字发票「" + redInvoiceNo + "」");
        }
        LocalDate today = LocalDate.now();
        LocalDate redDate = request.redDate() == null ? today : request.redDate();
        if (redDate.isAfter(today)) {
            throw new BizException("红冲日期不能晚于今天");
        }
        if (invoice.getInvoiceDate() != null && redDate.isBefore(invoice.getInvoiceDate())) {
            throw new BizException("红冲日期不能早于原票开票日期 " + invoice.getInvoiceDate());
        }
        // 逐行占额度（条件 UPDATE 守 red_amount + amount <= invoice_amount）
        for (int i = 0; i < targets.size(); i++) {
            PurchaseInvoiceItem item = targets.get(i);
            if (itemMapper.addRedAmount(item.getId(), amounts.get(i)) == 0) {
                throw new BizException("「" + item.getReceiptNo() + "」红冲失败，该行额度已被占用，请刷新后重试");
            }
        }
        BigDecimal amount = scale(total);
        BigDecimal taxRate = scale(invoice.getTaxRate());
        PurchaseInvoiceRed red = new PurchaseInvoiceRed();
        red.setRedNo(nextRedNo());
        red.setInvoiceId(invoice.getId());
        red.setInvoiceNo(invoice.getInvoiceNo());
        red.setSupplierId(invoice.getSupplierId());
        red.setSupplierName(invoice.getSupplierName());
        red.setRedInvoiceNo(redInvoiceNo);
        red.setRedDate(redDate);
        red.setAmount(amount);
        red.setTaxRate(taxRate);
        red.setTaxAmount(taxOf(amount, taxRate));
        red.setItemCount(targets.size());
        red.setReason(request.reason() == null ? "" : request.reason().trim());
        red.setRemark(trimToNull(request.remark()));
        red.setCreatedBy(operator);
        red.setCreatedAt(LocalDateTime.now());
        redMapper.insert(red);
        for (int i = 0; i < targets.size(); i++) {
            PurchaseInvoiceItem item = targets.get(i);
            PurchaseInvoiceRedItem row = new PurchaseInvoiceRedItem();
            row.setRedId(red.getId());
            row.setInvoiceItemId(item.getId());
            row.setReceiptId(item.getReceiptId());
            row.setReceiptNo(item.getReceiptNo());
            row.setAmount(amounts.get(i));
            row.setSortNo(i + 1);
            redItemMapper.insert(row);
        }
        return detail(id);
    }

    /** 某张票的红冲记录（红冲日期倒序，带逐行明细）。 */
    public List<PurchaseInvoiceViews.Red> reds(Long id) {
        requireInvoice(id);
        return redsOf(id);
    }

    /** 红冲单号：{@code PH + yyyyMMdd + 6 位当日序号}；撞号顺延（同 M81 的红冲单号做法）。 */
    private String nextRedNo() {
        String prefix = "PH" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        long seq = redMapper.selectCount(new LambdaQueryWrapper<PurchaseInvoiceRed>()
                .likeRight(PurchaseInvoiceRed::getRedNo, prefix)) + 1;
        for (int i = 0; i < 5; i++) {
            String candidate = prefix + String.format("%06d", seq + i);
            if (redMapper.selectCount(new LambdaQueryWrapper<PurchaseInvoiceRed>()
                    .eq(PurchaseInvoiceRed::getRedNo, candidate)) == 0) {
                return candidate;
            }
        }
        throw new BizException("红冲单号生成失败，请重试");
    }

    // ---------- 导出 ----------

    /**
     * 台账 CSV：与列表同一筛选，一行一张发票，覆盖的到货单号用「;」拼接。
     *
     * <p>超过 {@value #EXPORT_LIMIT} 行直接拒绝（不截断，免得导出一份半截账）。
     */
    public byte[] export(Long supplierId, Integer status, String from, String to, String keyword) {
        LocalDate start = parseDate(from);
        LocalDate end = parseDate(to);
        requireRange(start, end);
        String kw = normalizeKeyword(keyword);
        Integer st = normalizeStatus(status);
        LambdaQueryWrapper<PurchaseInvoice> wrapper = wrap(supplierId, st, start, end, kw)
                .orderByDesc(PurchaseInvoice::getInvoiceDate)
                .orderByDesc(PurchaseInvoice::getId);
        long total = invoiceMapper.selectCount(wrapper);
        if (total > EXPORT_LIMIT) {
            throw new BizException("导出最多 " + EXPORT_LIMIT + " 行，请缩小筛选范围");
        }
        List<PurchaseInvoice> invoices = invoiceMapper.selectList(wrapper);
        Map<Long, BigDecimal> red = redOf(invoices.stream().map(PurchaseInvoice::getId).toList());
        Map<Long, List<String>> receiptNos = new LinkedHashMap<>();
        if (!invoices.isEmpty()) {
            List<Long> ids = invoices.stream().map(PurchaseInvoice::getId).toList();
            for (PurchaseInvoiceItem item : itemMapper.selectList(new LambdaQueryWrapper<PurchaseInvoiceItem>()
                    .in(PurchaseInvoiceItem::getInvoiceId, ids)
                    .orderByAsc(PurchaseInvoiceItem::getSortNo)
                    .orderByAsc(PurchaseInvoiceItem::getId))) {
                receiptNos.computeIfAbsent(item.getInvoiceId(), key -> new ArrayList<>()).add(item.getReceiptNo());
            }
        }
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("invoiceNo", "supplierName", "invoiceDate", "amount", "redAmount", "netAmount", "taxRate",
                "taxAmount", "totalAmount", "itemCount", "status", "createdBy", "remark", "receiptNos"));
        for (PurchaseInvoice invoice : invoices) {
            List<String> line = new ArrayList<>();
            line.add(nullToEmpty(invoice.getInvoiceNo()));
            line.add(nullToEmpty(invoice.getSupplierName()));
            line.add(invoice.getInvoiceDate() == null ? "" : invoice.getInvoiceDate().toString());
            line.add(money(invoice.getAmount()));
            BigDecimal redAmount = red.getOrDefault(invoice.getId(), BigDecimal.ZERO);
            line.add(money(redAmount));
            line.add(money(PurchaseInvoiceViews.netAmountOf(invoice.getAmount(), redAmount)));
            line.add(money(invoice.getTaxRate()));
            line.add(money(invoice.getTaxAmount()));
            line.add(money(invoice.getTotalAmount()));
            line.add(String.valueOf(invoice.getItemCount() == null ? 0 : invoice.getItemCount()));
            line.add(PurchaseInvoiceViews.statusLabelOf(invoice.getStatus() == null ? 1 : invoice.getStatus()));
            line.add(nullToEmpty(invoice.getCreatedBy()));
            line.add(nullToEmpty(invoice.getRemark()));
            line.add(String.join(";", receiptNos.getOrDefault(invoice.getId(), List.of())));
            rows.add(line);
        }
        return (CsvCodec.BOM + csvCodec.build(rows)).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 内部 ----------

    private LambdaQueryWrapper<PurchaseInvoice> wrap(Long supplierId, Integer status, LocalDate from,
                                                     LocalDate to, String keyword) {
        LambdaQueryWrapper<PurchaseInvoice> wrapper = new LambdaQueryWrapper<PurchaseInvoice>()
                .eq(supplierId != null && supplierId > 0, PurchaseInvoice::getSupplierId, supplierId)
                .isNull(supplierId != null && supplierId == 0, PurchaseInvoice::getSupplierId)
                .eq(status != null, PurchaseInvoice::getStatus, status)
                .ge(from != null, PurchaseInvoice::getInvoiceDate, from)
                .le(to != null, PurchaseInvoice::getInvoiceDate, to);
        if (keyword != null) {
            wrapper.and(w -> w.like(PurchaseInvoice::getInvoiceNo, keyword)
                    .or().like(PurchaseInvoice::getSupplierName, keyword));
        }
        return wrapper;
    }

    private PurchaseInvoice requireInvoice(Long id) {
        PurchaseInvoice invoice = id == null ? null : invoiceMapper.selectById(id);
        if (invoice == null) {
            throw new BizException("发票不存在，请刷新后重试");
        }
        return invoice;
    }

    /** 一次 IN 取回到货单口径，再按 id 建表（不给每行多查一次）。 */
    private Map<Long, ReceiptAmountRow> receiptAmountsOf(List<Long> receiptIds) {
        Map<Long, ReceiptAmountRow> map = new LinkedHashMap<>();
        if (receiptIds == null || receiptIds.isEmpty()) {
            return map;
        }
        for (ReceiptAmountRow row : queryMapper.selectReceiptAmounts(receiptIds)) {
            map.put(row.receiptId(), row);
        }
        return map;
    }

    private static List<PurchaseInvoiceRequests.Item> normalizeItems(List<PurchaseInvoiceRequests.Item> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException("请至少选择一张到货单");
        }
        if (items.size() > MAX_ITEMS) {
            throw new BizException("一张发票最多开 " + MAX_ITEMS + " 张到货单");
        }
        Map<Long, PurchaseInvoiceRequests.Item> unique = new LinkedHashMap<>();
        for (PurchaseInvoiceRequests.Item item : items) {
            if (item == null || item.receiptId() == null) {
                throw new BizException("请选择到货单");
            }
            if (unique.putIfAbsent(item.receiptId(), item) != null) {
                throw new BizException("同一张到货单只能填一次：" + item.receiptId());
            }
        }
        return new ArrayList<>(unique.values());
    }

    /** 税率只收 0 / 6 / 9 / 13（百分数），其它一律拒。 */
    static BigDecimal requireTaxRate(BigDecimal taxRate) {
        if (taxRate == null) {
            throw new BizException("请选择税率");
        }
        BigDecimal normalized = scale(taxRate);
        for (BigDecimal allowed : TAX_RATES) {
            if (allowed.compareTo(normalized) == 0) {
                return normalized;
            }
        }
        throw new BizException("税率只能是 0 / 6 / 9 / 13");
    }

    /** 税额 = 不含税 × 税率 / 100，2 位 HALF_UP（与 {@code DECIMAL(14,2)} 一致）。 */
    static BigDecimal taxOf(BigDecimal amount, BigDecimal rate) {
        BigDecimal base = amount == null ? BigDecimal.ZERO : amount;
        BigDecimal percent = rate == null ? BigDecimal.ZERO : rate;
        return base.multiply(percent)
                .divide(BigDecimal.valueOf(100), PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** 日期解析唯一入口：非法一律「日期格式不正确」（用 {@code LocalDate} 绑定会被兜底成 500）。 */
    public static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new BizException("日期格式不正确");
        }
    }

    private static void requireRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BizException("起始日期不能晚于结束日期");
        }
    }

    private static Integer normalizeStatus(Integer status) {
        if (status == null) {
            return null;
        }
        if (status != PurchaseInvoice.ACTIVE && status != PurchaseInvoice.VOIDED) {
            throw new BizException("状态只能是 1（有效）或 2（已作废）");
        }
        return status;
    }

    private static String normalizeKeyword(String keyword) {
        String kw = trimToNull(keyword);
        if (kw == null) {
            return null;
        }
        if (kw.length() > MAX_KEYWORD) {
            throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
        }
        return kw;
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

    private static String money(BigDecimal value) {
        return scale(value).toPlainString();
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? null : value.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 发票台账一行（M80 起带已付维度）。
     *
     * <p>已付只算有效付款单（{@code status = 0}）；未付与付款状态在这里现算，表里不存第二份。
     * 作废票不参与付款，未付恒等于票额（哪怕之前付过钱——那笔钱属于「票作废前」，
     * 仍留在付款单上，不在这里回滚）。
     */
    private static PurchaseInvoiceViews.Row toRow(PurchaseInvoice invoice, BigDecimal paid, BigDecimal redAmount) {
        int status = invoice.getStatus() == null ? PurchaseInvoice.ACTIVE : invoice.getStatus();
        BigDecimal amount = scale(invoice.getAmount());
        BigDecimal settled = scale(paid == null ? BigDecimal.ZERO : paid);
        BigDecimal red = scale(redAmount == null ? BigDecimal.ZERO : redAmount);
        // 作废票不参与额度计算：它的红冲（若有）也一并归零，否则「净票额」会小于 0 被收敛掉、
        // 页面却显示「已红冲」——作废即全额释放，红冲不再是有效事实（M82 §2.5）。
        BigDecimal effectiveRed = status == 2 ? BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE) : red;
        BigDecimal net = PurchaseInvoiceViews.netAmountOf(amount, effectiveRed);
        int payStatus = status == 2 ? PurchaseInvoiceViews.PAY_STATUS_UNPAID
                : PurchaseInvoiceViews.payStatusOf(amount, settled);
        int redStatus = status == 2 ? PurchaseInvoiceViews.RED_NONE
                : PurchaseInvoiceViews.redStatusOf(amount, effectiveRed);
        return new PurchaseInvoiceViews.Row(invoice.getId(), invoice.getInvoiceNo(), invoice.getSupplierId(),
                invoice.getSupplierName(), invoice.getInvoiceDate(), amount,
                scale(invoice.getTaxRate()), scale(invoice.getTaxAmount()), scale(invoice.getTotalAmount()),
                invoice.getItemCount() == null ? 0 : invoice.getItemCount(), status,
                PurchaseInvoiceViews.statusLabelOf(status), invoice.getRemark(), invoice.getCreatedBy(),
                invoice.getCreatedAt(), settled, PurchaseInvoiceViews.unpaidOf(status, amount, settled),
                payStatus, PurchaseInvoiceViews.payStatusLabelOf(payStatus), effectiveRed, net,
                redStatus, PurchaseInvoiceViews.redStatusLabelOf(redStatus),
                PurchaseInvoiceViews.overPaidOf(settled, net));
    }

    /** 一次 IN 取回这批发票的已红冲合计（不给每张票多查一次）。 */
    private Map<Long, BigDecimal> redOf(List<Long> invoiceIds) {
        Map<Long, BigDecimal> map = new LinkedHashMap<>();
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return map;
        }
        for (InvoiceRedRow row : redMapper.selectRedByInvoices(invoiceIds)) {
            map.put(row.invoiceId(), scale(row.redAmount() == null ? BigDecimal.ZERO : row.redAmount()));
        }
        return map;
    }

    /** 某张票的红冲记录（倒序）连同逐行明细。 */
    private List<PurchaseInvoiceViews.Red> redsOf(Long invoiceId) {
        List<PurchaseInvoiceRedRow> heads = redMapper.selectByInvoice(invoiceId);
        if (heads.isEmpty()) {
            return List.of();
        }
        Map<Long, List<PurchaseInvoiceViews.RedLine>> items = new LinkedHashMap<>();
        for (RedItemRow row : redMapper.selectItems(heads.stream().map(PurchaseInvoiceRedRow::id).toList())) {
            items.computeIfAbsent(row.redId(), key -> new ArrayList<>())
                    .add(new PurchaseInvoiceViews.RedLine(row.receiptNo(), scale(row.amount())));
        }
        List<PurchaseInvoiceViews.Red> reds = new ArrayList<>();
        for (PurchaseInvoiceRedRow head : heads) {
            reds.add(new PurchaseInvoiceViews.Red(head.redNo(), head.invoiceNo(), head.redInvoiceNo(),
                    head.redDate(), scale(head.amount()), scale(head.taxAmount()),
                    head.itemCount() == null ? 0 : head.itemCount(), head.reason(), head.remark(),
                    head.createdBy(), head.createdAt(),
                    items.getOrDefault(head.id(), List.of())));
        }
        return reds;
    }

    /** 一次 IN 取回这批发票的已付合计（不给每张票多查一次）。 */
    private Map<Long, BigDecimal> paidOf(List<Long> invoiceIds) {
        Map<Long, BigDecimal> map = new LinkedHashMap<>();
        if (invoiceIds == null || invoiceIds.isEmpty()) {
            return map;
        }
        for (InvoicePaidRow row : queryMapper.selectInvoicePaid(invoiceIds)) {
            map.put(row.invoiceId(), scale(row.paidAmount() == null ? BigDecimal.ZERO : row.paidAmount()));
        }
        return map;
    }

    /**
     * 见票付款的选票清单（M80）：某供应商当前还能付的票对。
     *
     * <p>可付上限只有一份算式：票级 {@code 票额 − 本票对已付}、单级 {@code min(应付, 已开票) − 已付}，
     * 两者取小（{@code payableNow}）。单级那一份直接复用 {@code PurchasePaymentService.invoiceCapOf}，
     * 不在发票域再写一遍。
     */
    public PurchaseInvoiceViews.PaymentOptions paymentOptions(Long supplierId, String keyword, Integer limit) {
        String kw = normalizeKeyword(keyword);
        int size = limit == null ? 50 : Math.min(Math.max(limit, 1), MAX_PAYMENT_OPTIONS);
        List<PurchaseInvoiceViews.PaymentOption> records = new ArrayList<>();
        for (PaymentPairRow pair : queryMapper.selectPaymentOptions(supplierId, kw, size)) {
            BigDecimal invoiceAmount = scale(pair.invoiceAmount());
            BigDecimal pairPaid = scale(pair.pairPaidAmount());
            BigDecimal invoiceOpen = invoiceAmount.subtract(pairPaid).max(BigDecimal.ZERO)
                    .setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
            BigDecimal receiptCap = PurchasePaymentService.invoiceCapOf(pair.payableAmount(),
                    scale(pair.invoicedAmount()), scale(pair.receiptPaidAmount()));
            BigDecimal payableNow = invoiceOpen.min(receiptCap);
            records.add(new PurchaseInvoiceViews.PaymentOption(pair.receiptId(), pair.receiptNo(),
                    pair.arrivedAt(), pair.supplierId(), pair.supplierName(), pair.invoiceId(), pair.invoiceNo(),
                    pair.invoiceDate(), invoiceAmount, pairPaid, invoiceOpen, payableNow));
        }
        return new PurchaseInvoiceViews.PaymentOptions(records);
    }
}
