package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.BankStatementRequests;
import com.yichen.mall.replenish.dto.BankStatementViews;
import com.yichen.mall.replenish.entity.BankStatement;
import com.yichen.mall.replenish.entity.BankStatementLine;
import com.yichen.mall.replenish.mapper.AccountFlowRow;
import com.yichen.mall.replenish.mapper.BankStatementLineMapper;
import com.yichen.mall.replenish.mapper.BankStatementLineRow;
import com.yichen.mall.replenish.mapper.BankStatementMapper;
import com.yichen.mall.replenish.mapper.BankStatementRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 银行对账单导入、勾对与余额调节（M76）。
 *
 * <p>八条硬规则：
 * <ol>
 *   <li><b>对账单绝不进余额</b>：余额仍是 M73 的六来源现算，对账单只是外部参照物；
 *       任何「按对账单改余额」的实现都是本里程碑的红线；</li>
 *   <li><b>账面期末不另算</b>：直接调 {@link PaymentAccountService#rangeSummary}（结账快照语义一并继承）；</li>
 *   <li><b>有效流水判据唯一</b>：由 {@code BankStatementLineMapper.selectOpenFlows} 的 WHERE 承担，
 *       与日记账逐日聚合同一批（回款 {@code status=1}、付款/费用/转账 {@code status=0}）；</li>
 *   <li><b>勾对锚点全局唯一</b>：同一 {@code (account, source, refId)} 在所有批次里只能被勾一次，
 *       不建唯一键（约束对象是跨表组合 + 逻辑删除）；</li>
 *   <li><b>只勾唯一候选</b>：同金额同日多笔留待手工（{@code BankMatchRules.uniqueCandidate}）；</li>
 *   <li><b>定稿要平</b>：银行期末余额非空且差额为 0 才允许定稿；定稿后勾对冻结，可取消定稿；</li>
 *   <li><b>删除只允许「未定稿且零勾对」</b>：批次是外部数据拷贝，删了不可恢复；</li>
 *   <li><b>账户名与编码快照</b>：改名不改历史（同 M57/M61/M74/M75）。</li>
 * </ol>
 *
 * <p>单号 {@code BD + yyyyMMdd + 6 位当日序号}，撞号现查顺延。
 */
@Service
public class BankStatementService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final long DEFAULT_PAGE_SIZE = 20;
    private static final long MAX_PAGE_SIZE = 100;
    private static final int MAX_NO_RETRY = 20;
    private static final int MAX_REMARK = 255;
    /** 一次取出的「未勾流水 / 全部流水」上限：一个月的账不会超过这个量级。 */
    private static final int FLOW_POOL_LIMIT = 1000;

    private final BankStatementMapper statementMapper;
    private final BankStatementLineMapper lineMapper;
    private final PaymentAccountMapper accountMapper;
    private final PaymentAccountService accountService;
    private final BankStatementCsv csv;
    private final CsvCodec csvCodec;

    public BankStatementService(BankStatementMapper statementMapper, BankStatementLineMapper lineMapper,
                                PaymentAccountMapper accountMapper, PaymentAccountService accountService,
                                BankStatementCsv csv, CsvCodec csvCodec) {
        this.statementMapper = statementMapper;
        this.lineMapper = lineMapper;
        this.accountMapper = accountMapper;
        this.accountService = accountService;
        this.csv = csv;
        this.csvCodec = csvCodec;
    }

    // ---------- 读 ----------

    /** 批次列表：KPI 全店口径（不受筛选影响），行按 period_to DESC。 */
    public BankStatementViews.ListView list(Long accountId, String status, String fromText, String toText,
                                            long pageNo, long pageSize) {
        LocalDate from = parseDate(fromText);
        LocalDate to = parseDate(toText);
        if (from != null && to != null && to.isBefore(from)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "结束日期不能早于开始日期");
        }
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        long total = statementMapper.countRows(accountId, st, from, to);
        List<BankStatementViews.Row> rows = new ArrayList<>();
        for (BankStatementRow row : statementMapper.selectRows(accountId, st, from, to, (pn - 1) * ps, ps)) {
            rows.add(toRow(row));
        }
        BankStatementRow latest = statementMapper.selectLatest();
        BigDecimal latestVariance = null;
        if (latest != null) {
            BankStatement statement = statementMapper.selectById(latest.id());
            if (statement != null) {
                latestVariance = reconcileOf(statement).variance();
            }
        }
        BankStatementViews.Totals totals = new BankStatementViews.Totals(
                statementMapper.countRows(null, null, null, null),
                statementMapper.countByStatus(BankStatement.STATUS_OPEN),
                statementMapper.countPendingLines(),
                latest == null ? null : latest.batchNo(),
                latestVariance);
        return new BankStatementViews.ListView(pn, ps, total, totals, rows);
    }

    /** 批次详情：头 + 调节表 + 逐行（带账内单号）+ 账有银无段。 */
    public BankStatementViews.Detail detail(long id) {
        BankStatement statement = requireStatement(id);
        return detailOf(statement);
    }

    // ---------- 导入 ----------

    /** 导入预览：只校验不落库；停用账户允许（历史期间对账），但给 warning。 */
    public BankStatementViews.Preview preview(Long accountId, byte[] bytes) {
        PaymentAccountRow account = requireAccount(accountId);
        List<String> warnings = new ArrayList<>();
        if (bytes == null || bytes.length == 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请上传对账单文件");
        }
        if (bytes.length > BankMatchRules.MAX_FILE_BYTES) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "对账单文件不能超过 2MB");
        }
        BankStatementCsv.Parsed parsed = csv.parse(new String(bytes, StandardCharsets.UTF_8));
        if (account.status() == null || account.status() != 1) {
            warnings.add("账户「" + account.name() + "」已停用，仍可对历史期间的对账单，请确认");
        }
        List<BankStatementViews.PreviewLine> sample = new ArrayList<>();
        for (BankStatementLine line : parsed.lines()) {
            if (sample.size() >= BankMatchRules.PREVIEW_SAMPLE) {
                break;
            }
            sample.add(new BankStatementViews.PreviewLine(line.getTxnDate(), line.getDirection(),
                    BankStatementViews.directionLabelOf(line.getDirection()), line.getAmount(),
                    line.getBalanceAfter(), line.getCounterparty(), line.getSummary(), line.getBankTxnNo()));
        }
        return new BankStatementViews.Preview(accountId, account.name(), account.status() != null && account.status() == 1,
                parsed.lines().size(), parsed.periodFrom(), parsed.periodTo(), parsed.statementBalance(),
                sample, parsed.errors(), warnings, parsed.errors().isEmpty());
    }

    /** 导入落库：一次写完批次与逐行，返回详情（此时还没勾对）。 */
    @Transactional
    public BankStatementViews.Detail create(Long accountId, String remark, byte[] bytes, String operator) {
        PaymentAccountRow account = requireAccount(accountId);
        String note = trimToNull(remark);
        if (note != null && note.length() > MAX_REMARK) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "备注最多 " + MAX_REMARK + " 字");
        }
        if (bytes == null || bytes.length == 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请上传对账单文件");
        }
        if (bytes.length > BankMatchRules.MAX_FILE_BYTES) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "对账单文件不能超过 2MB");
        }
        BankStatementCsv.Parsed parsed = csv.parse(new String(bytes, StandardCharsets.UTF_8));
        if (!parsed.errors().isEmpty()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), parsed.errors().get(0));
        }
        if (parsed.lines().isEmpty()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "对账单没有有效数据行");
        }
        BankStatement statement = new BankStatement();
        statement.setBatchNo(nextNo());
        statement.setAccountId(account.id());
        statement.setAccountCode(account.code());
        statement.setAccountName(account.name());
        statement.setPeriodFrom(parsed.periodFrom());
        statement.setPeriodTo(parsed.periodTo());
        statement.setLineCount(parsed.lines().size());
        statement.setStatementBalance(parsed.statementBalance());
        statement.setStatus(BankStatement.STATUS_OPEN);
        statement.setCreatedBy(operator);
        statement.setCreatedAt(LocalDateTime.now());
        statement.setRemark(note);
        statement.setTenantId(TenantContext.getTenantId());
        statement.setDeleted(0);
        statementMapper.insert(statement);
        for (BankStatementLine line : parsed.lines()) {
            line.setStatementId(statement.getId());
            line.setTenantId(TenantContext.getTenantId());
            line.setDeleted(0);
            lineMapper.insert(line);
        }
        return detailOf(statement);
    }

    // ---------- 勾对 ----------

    /** 自动勾对：同账户 + 同方向 + 同金额 + 日期窗口内唯一候选才勾。 */
    @Transactional
    public BankStatementViews.AutoMatchResult autoMatch(long id, String operator) {
        BankStatement statement = requireStatement(id);
        requireOpen(statement);
        List<BankStatementLineRow> lines = lineMapper.selectLines(id);
        List<AccountFlowRow> pool = new ArrayList<>(openFlows(statement));
        int matched = 0;
        int ambiguous = 0;
        int noCandidate = 0;
        LocalDateTime now = LocalDateTime.now();
        for (BankStatementLineRow line : lines) {
            if (line.matchSource() != null) {
                continue;
            }
            List<AccountFlowRow> candidates = new ArrayList<>();
            for (AccountFlowRow flow : pool) {
                if (BankMatchRules.matchable(line.txnDate(), line.direction(), line.amount(), flow)) {
                    candidates.add(flow);
                }
            }
            AccountFlowRow unique = BankMatchRules.uniqueCandidate(candidates);
            if (unique == null) {
                if (candidates.isEmpty()) {
                    noCandidate++;
                } else {
                    ambiguous++;
                }
                continue;
            }
            int rows = lineMapper.markMatched(line.id(), unique.source(), unique.refId(),
                    BankStatementLine.MATCH_AUTO, now, operator);
            if (rows == 1) {
                matched++;
                pool.remove(unique);
            }
        }
        long remain = lineMapper.countLines(id) - lineMapper.countMatched(id);
        return new BankStatementViews.AutoMatchResult(matched, ambiguous, noCandidate, (int) remain);
    }

    /** 某条银行行的可勾候选（同账户、同方向、同金额、窗口内、未勾），最多 20 条。 */
    public List<BankStatementViews.Flow> candidates(long statementId, long lineId) {
        BankStatement statement = requireStatement(statementId);
        BankStatementLineRow line = lineMapper.selectLine(lineId);
        if (line == null || !line.statementId().equals(statementId)) {
            throw new BizException("对账行不存在，请刷新后重试");
        }
        if (line.matchSource() != null) {
            return List.of();
        }
        List<BankStatementViews.Flow> result = new ArrayList<>();
        for (AccountFlowRow flow : openFlows(statement)) {
            if (!BankMatchRules.matchable(line.txnDate(), line.direction(), line.amount(), flow)) {
                continue;
            }
            result.add(toFlow(flow));
            if (result.size() >= BankMatchRules.MAX_CANDIDATES) {
                break;
            }
        }
        return result;
    }

    /** 手工勾对：一条银行行 → 一条账内流水（1:1）。 */
    @Transactional
    public BankStatementViews.Detail match(long lineId, BankStatementRequests.Match request, String operator) {
        BankStatementLineRow line = lineMapper.selectLine(lineId);
        if (line == null) {
            throw new BizException("对账行不存在，请刷新后重试");
        }
        BankStatement statement = requireStatement(line.statementId());
        requireOpen(statement);
        AccountFlowRow flow = null;
        for (AccountFlowRow candidate : openFlows(statement)) {
            if (candidate.source() == request.source() && candidate.refId().equals(request.refId())) {
                flow = candidate;
                break;
            }
        }
        if (flow == null) {
            throw new BizException("该笔账内流水不存在、已撤销或已被其他对账批次勾对");
        }
        if (!BankMatchRules.sameDirection(line.direction(), flow.direction())
                || !BankMatchRules.sameAmount(line.amount(), flow.amount())
                || !BankMatchRules.inWindow(line.txnDate(), BankMatchRules.dateOf(flow))) {
            throw new BizException("候选流水必须同账户、同方向、同金额");
        }
        int rows = lineMapper.markMatched(lineId, flow.source(), flow.refId(),
                BankStatementLine.MATCH_MANUAL, LocalDateTime.now(), operator);
        if (rows != 1) {
            throw new BizException("该行已被勾对，请刷新后重试");
        }
        return detailOf(statement);
    }

    /** 取消勾对：只允许未定稿批次。 */
    @Transactional
    public BankStatementViews.Detail unmatch(long lineId) {
        BankStatementLineRow line = lineMapper.selectLine(lineId);
        if (line == null) {
            throw new BizException("对账行不存在，请刷新后重试");
        }
        BankStatement statement = requireStatement(line.statementId());
        requireOpen(statement);
        if (lineMapper.clearMatch(lineId) != 1) {
            throw new BizException("该行未勾对");
        }
        return detailOf(statement);
    }

    // ---------- 定稿 ----------

    /** 定稿：银行期末余额非空且差额为 0；已定稿幂等返回。 */
    @Transactional
    public BankStatementViews.Detail settle(long id, String operator) {
        BankStatement statement = requireStatement(id);
        if (statement.getStatus() != null && statement.getStatus() == BankStatement.STATUS_SETTLED) {
            return detailOf(statement);
        }
        BankStatementViews.Reconcile reconcile = reconcileOf(statement);
        if (reconcile.statementBalance() == null) {
            throw new BizException("缺少银行期末余额，无法出具调节表");
        }
        if (!reconcile.balanced()) {
            throw new BizException("本期仍有差额 " + money(reconcile.variance()) + "，请先勾平再定稿");
        }
        if (statementMapper.settle(id, operator) != 1) {
            return detailOf(requireStatement(id));
        }
        return detailOf(requireStatement(id));
    }

    /** 取消定稿：已定稿 → 对账中；未定稿幂等返回。 */
    @Transactional
    public BankStatementViews.Detail unsettle(long id) {
        BankStatement statement = requireStatement(id);
        if (statement.getStatus() != null && statement.getStatus() == BankStatement.STATUS_OPEN) {
            return detailOf(statement);
        }
        statementMapper.unsettle(id);
        return detailOf(requireStatement(id));
    }

    /** 删除批次：只允许未定稿且零勾对。 */
    @Transactional
    public void delete(long id) {
        BankStatement statement = requireStatement(id);
        if (statement.getStatus() != null && statement.getStatus() == BankStatement.STATUS_SETTLED) {
            throw new BizException("已定稿批次不能删除");
        }
        if (lineMapper.countMatched(id) > 0) {
            throw new BizException("请先取消勾对再删除批次");
        }
        lineMapper.delete(new LambdaQueryWrapper<BankStatementLine>()
                .eq(BankStatementLine::getStatementId, id));
        statementMapper.deleteById(id);
    }

    // ---------- 导出 ----------

    /** CSV 导出：13 列（批次/账户/逐行/勾对结果），BOM + UTF-8，不走 {@code R<T>}。 */
    public byte[] export(long id) {
        BankStatement statement = requireStatement(id);
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("batchNo", "accountCode", "accountName", "txnDate", "direction", "amount",
                "balanceAfter", "counterparty", "summary", "bankTxnNo", "matchSource", "matchRefNo", "matchType"));
        Map<String, AccountFlowRow> flowIndex = flowIndexOf(statement);
        for (BankStatementLineRow line : lineMapper.selectLines(id)) {
            AccountFlowRow flow = line.matchSource() == null ? null
                    : flowIndex.get(keyOf(line.matchSource(), line.matchRefId()));
            rows.add(List.of(
                    statement.getBatchNo(),
                    nvl(statement.getAccountCode()),
                    nvl(statement.getAccountName()),
                    line.txnDate().toString(),
                    BankStatementViews.directionLabelOf(line.direction()),
                    money(line.amount()),
                    line.balanceAfter() == null ? "" : money(line.balanceAfter()),
                    nvl(line.counterparty()),
                    nvl(line.summary()),
                    nvl(line.bankTxnNo()),
                    line.matchSource() == null ? "" : BankStatementViews.sourceLabelOf(line.matchSource()),
                    flow == null ? "" : nvl(flow.refNo()),
                    line.matchType() == null ? "" : BankStatementViews.matchTypeLabelOf(line.matchType())));
        }
        return (CsvCodec.BOM + csvCodec.build(rows)).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 内部 ----------

    /** 详情组装：一次取区间 ±3 天流水（含已勾）用于补单号，一次取未勾流水用于账有银无段。 */
    private BankStatementViews.Detail detailOf(BankStatement statement) {
        Map<String, AccountFlowRow> flowIndex = flowIndexOf(statement);
        List<BankStatementLineRow> rows = lineMapper.selectLines(statement.getId());
        List<AccountFlowRow> open = openFlows(statement);
        List<BankStatementViews.Line> lines = new ArrayList<>();
        for (BankStatementLineRow line : rows) {
            AccountFlowRow flow = line.matchSource() == null ? null
                    : flowIndex.get(keyOf(line.matchSource(), line.matchRefId()));
            lines.add(new BankStatementViews.Line(line.id(), line.txnDate(), line.direction(),
                    BankStatementViews.directionLabelOf(line.direction()), line.amount(), line.balanceAfter(),
                    line.counterparty(), line.summary(), line.bankTxnNo(),
                    line.matchSource(), BankStatementViews.sourceLabelOf(line.matchSource()), line.matchRefId(),
                    flow == null ? null : flow.refNo(),
                    flow == null ? null : BankMatchRules.dateOf(flow),
                    line.matchType(), BankStatementViews.matchTypeLabelOf(line.matchType()),
                    line.matchedAt(), line.matchedBy()));
        }
        List<BankStatementViews.Flow> bookOnly = new ArrayList<>();
        for (AccountFlowRow flow : open) {
            LocalDate day = BankMatchRules.dateOf(flow);
            if (day != null && !day.isBefore(statement.getPeriodFrom())
                    && !day.isAfter(statement.getPeriodTo())) {
                bookOnly.add(toFlow(flow));
            }
        }
        return new BankStatementViews.Detail(toBatch(statement), reconcileOf(statement, rows, open), lines, bookOnly);
    }

    /** 调节表：账面期末现算 + 银有账无（未勾银行行）+ 账有银无（区间内未勾流水）。 */
    private BankStatementViews.Reconcile reconcileOf(BankStatement statement) {
        return reconcileOf(statement, lineMapper.selectLines(statement.getId()), openFlows(statement));
    }

    private BankStatementViews.Reconcile reconcileOf(BankStatement statement, List<BankStatementLineRow> rows,
                                                     List<AccountFlowRow> open) {
        PaymentAccountRow account = accountMapper.selectRow(statement.getAccountId());
        BigDecimal book = BigDecimal.ZERO;
        if (account != null) {
            book = nz(accountService.rangeSummary(account, statement.getPeriodFrom(), statement.getPeriodTo())
                    .closingBalance());
        }
        BigDecimal bankOnly = BigDecimal.ZERO;
        for (BankStatementLineRow line : rows) {
            if (line.matchSource() != null) {
                continue;
            }
            BigDecimal amount = nz(line.amount());
            bankOnly = line.direction() != null && line.direction() == BankStatement.DIRECTION_IN
                    ? bankOnly.add(amount)
                    : bankOnly.subtract(amount);
        }
        BigDecimal bookOnly = BigDecimal.ZERO;
        for (AccountFlowRow flow : open) {
            LocalDate day = BankMatchRules.dateOf(flow);
            if (day == null || day.isBefore(statement.getPeriodFrom()) || day.isAfter(statement.getPeriodTo())) {
                continue;
            }
            BigDecimal amount = nz(flow.amount());
            bookOnly = flow.direction() != null && flow.direction() == AccountFlowRow.DIRECTION_IN
                    ? bookOnly.add(amount)
                    : bookOnly.subtract(amount);
        }
        return BankReconcile.of(statement.getStatementBalance(), book, bankOnly, bookOnly);
    }

    /** 该账户在本批区间 ± 窗口内「有效且未被勾」的流水（账有银无 / 候选 / 自动勾对共用）。 */
    private List<AccountFlowRow> openFlows(BankStatement statement) {
        return lineMapper.selectOpenFlows(statement.getAccountId(),
                statement.getPeriodFrom().minusDays(BankMatchRules.WINDOW_DAYS).atStartOfDay(),
                statement.getPeriodTo().plusDays(BankMatchRules.WINDOW_DAYS + 1).atStartOfDay(),
                null, null, null, FLOW_POOL_LIMIT);
    }

    /** 区间 ± 窗口内的全部流水（含已勾与已撤销），只用于把已勾行补出单号。 */
    private Map<String, AccountFlowRow> flowIndexOf(BankStatement statement) {
        Map<String, AccountFlowRow> index = new HashMap<>();
        for (AccountFlowRow flow : accountMapper.selectFlows(statement.getAccountId(),
                statement.getPeriodFrom().minusDays(BankMatchRules.WINDOW_DAYS).atStartOfDay(),
                statement.getPeriodTo().plusDays(BankMatchRules.WINDOW_DAYS + 1).atStartOfDay(),
                null, 0, FLOW_POOL_LIMIT)) {
            index.put(keyOf(flow.source(), flow.refId()), flow);
        }
        return index;
    }

    private static String keyOf(Integer source, Long refId) {
        return source + "#" + refId;
    }

    private BankStatementViews.Row toRow(BankStatementRow row) {
        Integer status = row.status();
        return new BankStatementViews.Row(row.id(), row.batchNo(), row.accountId(), row.accountCode(),
                row.accountName(), row.periodFrom(), row.periodTo(), nzInt(row.lineCount()), nzLong(row.matchedCount()),
                row.statementBalance(), status == null ? 0 : status, BankStatementViews.statusLabelOf(status),
                row.createdBy(), row.createdAt(), row.settledAt(), row.remark());
    }

    private BankStatementViews.Batch toBatch(BankStatement statement) {
        Integer status = statement.getStatus();
        return new BankStatementViews.Batch(statement.getId(), statement.getBatchNo(), statement.getAccountId(),
                statement.getAccountCode(), statement.getAccountName(), statement.getPeriodFrom(),
                statement.getPeriodTo(), nzInt(statement.getLineCount()),
                lineMapper.countMatched(statement.getId()), statement.getStatementBalance(),
                status == null ? 0 : status, BankStatementViews.statusLabelOf(status),
                statement.getCreatedBy(), statement.getCreatedAt(), statement.getSettledBy(),
                statement.getSettledAt(), statement.getRemark());
    }

    private BankStatementViews.Flow toFlow(AccountFlowRow flow) {
        LocalDate day = BankMatchRules.dateOf(flow);
        return new BankStatementViews.Flow(flow.source() == null ? 0 : flow.source(),
                BankStatementViews.sourceLabelOf(flow.source()), flow.refId(), flow.refNo(), day,
                flow.direction() == null ? 0 : flow.direction(),
                BankStatementViews.directionLabelOf(flow.direction()), nz(flow.amount()),
                flow.partyName(), flow.remark());
    }

    private PaymentAccountRow requireAccount(Long accountId) {
        if (accountId == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择对账账户");
        }
        PaymentAccountRow row = accountMapper.selectRow(accountId);
        if (row == null) {
            throw new BizException("对账账户不存在，请刷新后重试");
        }
        return row;
    }

    private BankStatement requireStatement(Long id) {
        BankStatement statement = id == null ? null : statementMapper.selectById(id);
        if (statement == null) {
            throw new BizException("对账批次不存在，请刷新后重试");
        }
        return statement;
    }

    private static void requireOpen(BankStatement statement) {
        if (statement.getStatus() != null && statement.getStatus() == BankStatement.STATUS_SETTLED) {
            throw new BizException("批次已定稿，请先取消定稿");
        }
    }

    /** 单号：{@code BD + yyyyMMdd + 6 位}，撞号顺延（最多试 20 次）。 */
    private String nextNo() {
        String prefix = BankStatement.NO_PREFIX + LocalDate.now().format(DAY);
        for (int seq = 1; seq <= MAX_NO_RETRY; seq++) {
            String no = prefix + String.format("%06d", seq);
            if (statementMapper.countNo(no) == 0) {
                return no;
            }
        }
        throw new BizException("对账批次号生成失败，请稍后重试");
    }

    private static Integer normalizeStatus(String status) {
        String text = trimToNull(status);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return value == BankStatement.STATUS_OPEN || value == BankStatement.STATUS_SETTLED ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static LocalDate parseDate(String text) {
        String value = trimToNull(text);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (RuntimeException ex) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "日期格式不正确");
        }
    }

    private static String trimToNull(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        return value.isEmpty() ? null : value;
    }

    private static String nvl(String text) {
        return text == null ? "" : text;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static int nzInt(Integer value) {
        return value == null ? 0 : value;
    }

    private static long nzLong(Long value) {
        return value == null ? 0L : value;
    }

    private static String money(BigDecimal value) {
        return nz(value).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

}
