package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.dto.AccountCloseRequests;
import com.yichen.mall.replenish.dto.AccountCloseViews;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.entity.AccountClose;
import com.yichen.mall.replenish.entity.AccountCloseItem;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.AccountCloseItemMapper;
import com.yichen.mall.replenish.mapper.AccountCloseItemRow;
import com.yichen.mall.replenish.mapper.AccountCloseMapper;
import com.yichen.mall.replenish.mapper.AccountCloseRow;
import com.yichen.mall.replenish.mapper.ClosedPeriodRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 资金结账与反结账（M75）：把「这一期我认了」落成快照并锁住区间。
 *
 * <p>七条硬规则：
 * <ol>
 *   <li><b>快照不写第二套口径</b>：五数全部来自 {@link PaymentAccountService#rangeSummary}，
 *       与日记账共用同一份逐日聚合——两份口径漂移就是「结账期末和日记账对不上」（同 M72 的教训）；</li>
 *   <li><b>不许结未来的账</b>：{@code to <= 今天}，区间最长 366 天；</li>
 *   <li><b>同一账户同一日期不能被两批覆盖</b>：逐账户 {@code selectOverlap} 预检，整批拒绝；
 *       不建带 deleted 的唯一键（约束对象是范围，不是等值）；</li>
 *   <li><b>快照永不回写</b>：结账后发生的跨期退款只体现为「快照 vs 实时」的差异，不改历史；</li>
 *   <li><b>反结账只剥最后一期</b>：该账户有更晚的已结账区间必须先重开它，
 *       否则历史会「中间挖空」，锁定判定与日记账锚点都变得含糊；</li>
 *   <li><b>反结账只置状态、留原因、明细不删</b>：审计要看到「曾经结过、后来为什么重开」；</li>
 *   <li><b>明细保存账户名快照</b>：改名不回刷（同 M57/M61/M74）。</li>
 * </ol>
 *
 * <p>单号 {@code JS + yyyyMMdd + 6 位当日序号}，撞号现查顺延。
 */
@Service
public class AccountCloseService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int MAX_ACCOUNTS = 50;
    private static final int MAX_REMARK = 255;
    private static final int MAX_REASON = 100;
    private static final long DEFAULT_PAGE_SIZE = 20;
    private static final long MAX_PAGE_SIZE = 100;
    private static final int MAX_NO_RETRY = 20;
    /** 结账区间上限：一次最多结一年（与日记账的 366 天同一口径）。 */
    private static final int MAX_RANGE_DAYS = 366;

    private final AccountCloseMapper closeMapper;
    private final AccountCloseItemMapper itemMapper;
    private final PaymentAccountMapper accountMapper;
    private final PaymentAccountService accountService;
    private final CsvCodec csvCodec;

    public AccountCloseService(AccountCloseMapper closeMapper, AccountCloseItemMapper itemMapper,
                               PaymentAccountMapper accountMapper, PaymentAccountService accountService,
                               CsvCodec csvCodec) {
        this.closeMapper = closeMapper;
        this.itemMapper = itemMapper;
        this.accountMapper = accountMapper;
        this.accountService = accountService;
        this.csvCodec = csvCodec;
    }

    // ---------- 读 ----------

    /** 批次列表：区间按「与本批有交集」判，账户用 EXISTS，状态可选；KPI 只算最近一期的差异。 */
    public AccountCloseViews.ListView list(String fromText, String toText, Long accountId, String status,
                                           long pageNo, long pageSize) {
        LocalDate from = parseDate(fromText);
        LocalDate to = parseDate(toText);
        if (from != null && to != null && to.isBefore(from)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "结束日期不能早于开始日期");
        }
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        long total = closeMapper.countRows(from, to, accountId, st);
        long offset = (pn - 1) * ps;
        List<AccountCloseViews.Row> rows = new ArrayList<>();
        for (AccountCloseRow row : closeMapper.selectRows(from, to, accountId, st, offset, ps)) {
            rows.add(toRow(row));
        }
        AccountCloseRow latest = closeMapper.selectLatestClosed();
        List<AccountCloseViews.Item> latestItems = latest == null ? List.of() : itemsOf(toRow(latest));
        BigDecimal latestVariance = zero();
        for (AccountCloseViews.Item item : latestItems) {
            if (item.variance() != null) {
                latestVariance = latestVariance.add(item.variance());
            }
        }
        AccountCloseViews.Totals kpi = new AccountCloseViews.Totals(
                closeMapper.countByStatus(AccountClose.STATUS_CLOSED),
                closeMapper.countByStatus(AccountClose.STATUS_REOPENED),
                closeMapper.selectClosedUntil(),
                latest == null ? null : latest.closeNo(),
                latest == null ? 0L : nzLong(latest.accountCount()),
                latestVariance);
        return new AccountCloseViews.ListView(pn, ps, total, kpi, rows);
    }

    /** 批次详情：批次 + 逐账户快照 + 每行实时重算的期末与差异。 */
    public AccountCloseViews.Detail detail(Long id) {
        AccountCloseViews.Row row = toRow(requireClose(id));
        return new AccountCloseViews.Detail(row, itemsOf(row));
    }

    // ---------- 写 ----------

    /** 建结账批次：校验 → 重叠预检 → 插批次 → 逐账户落快照（同一事务）。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.FINANCE, action = "account.close", name = "期末结账",
            targetType = "account")
    public AccountCloseViews.Detail create(AccountCloseRequests.Save request, String operator) {
        LocalDate from = request.from();
        LocalDate to = request.to();
        if (from == null || to == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择结账区间");
        }
        if (to.isBefore(from)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "结束日期不能早于开始日期");
        }
        if (to.isAfter(LocalDate.now())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "不能结未来的账");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "结账区间不能超过 " + MAX_RANGE_DAYS + " 天");
        }
        String remark = limitText(request.remark(), MAX_REMARK, "备注");
        boolean explicit = request.accountIds() != null && !request.accountIds().isEmpty();
        List<PaymentAccount> accounts = explicit ? accountsOf(request.accountIds()) : enabledAccounts();
        int scope = explicit ? AccountClose.SCOPE_SINGLE : AccountClose.SCOPE_ALL;

        // 重叠预检：整批拒绝，避免「结了一半」的批次
        for (PaymentAccount account : accounts) {
            ClosedPeriodRow overlap = itemMapper.selectOverlap(account.getId(), from, to);
            if (overlap != null) {
                throw new BizException("账户「" + account.getName() + "」在 " + overlap.periodFrom()
                        + " 已结账（结账单 " + overlap.closeNo() + "），同一区间不能重复结账");
            }
        }

        AccountClose close = new AccountClose();
        close.setCloseNo(nextNo());
        close.setPeriodFrom(from);
        close.setPeriodTo(to);
        close.setScope(scope);
        close.setAccountCount(accounts.size());
        close.setStatus(AccountClose.STATUS_CLOSED);
        close.setCreatedBy(operator);
        close.setCreatedAt(LocalDateTime.now());
        close.setRemark(remark);
        close.setTenantId(TenantContext.getTenantId());
        closeMapper.insert(close);

        for (PaymentAccount account : accounts) {
            PaymentAccountRow row = accountMapper.selectRow(account.getId());
            if (row == null) {
                continue;
            }
            PaymentAccountViews.RangeSummary summary = accountService.rangeSummary(row, from, to);
            AccountCloseItem item = new AccountCloseItem();
            item.setCloseId(close.getId());
            item.setAccountId(row.id());
            item.setAccountName(row.name());
            item.setOpeningBalance(summary.openingBalance());
            item.setInflow(summary.inflow());
            item.setOutflow(summary.outflow());
            item.setClosingBalance(summary.closingBalance());
            item.setPaidAmount(summary.paidAmount());
            item.setReceivedAmount(summary.receivedAmount());
            item.setExpenseAmount(summary.expenseAmount());
            item.setTransferIn(summary.transferIn());
            item.setTransferOut(summary.transferOut());
            item.setPrepaidAmount(summary.prepaidAmount());
            item.setPrepaidRefundAmount(summary.prepaidRefundAmount());
            item.setDayCount(summary.dayCount());
            item.setTenantId(TenantContext.getTenantId());
            itemMapper.insert(item);
        }
        AuditContext.summary("结账 " + from + " 至 " + to + "，锁定 " + accounts.size() + " 个账户");
        AuditContext.target(close.getId(), close.getCloseNo());
        AuditContext.detail("periodFrom", from);
        AuditContext.detail("periodTo", to);
        AuditContext.detail("accountCount", accounts.size());
        AuditContext.detail("scope", explicit ? "指定账户" : "全部启用账户");
        return detail(close.getId());
    }

    /** 反结账：只剥最后一期、原因必填；重复反结账幂等返回当前批次。 */
    @Transactional(rollbackFor = Exception.class)
    public AccountCloseViews.Detail reopen(Long id, AccountCloseRequests.Reopen request, String operator) {
        AccountClose close = requireClose(id);
        if (close.getStatus() != null && close.getStatus() == AccountClose.STATUS_REOPENED) {
            return detail(id);
        }
        String reason = limitText(request == null ? null : request.reason(), MAX_REASON, "反结账原因");
        if (reason == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写反结账原因");
        }
        for (AccountCloseViews.Item item : itemsOf(toRow(close))) {
            ClosedPeriodRow later = itemMapper.selectLaterClosed(item.accountId(), close.getPeriodTo());
            if (later != null) {
                throw new BizException("账户「" + item.accountName() + "」在 " + later.periodFrom()
                        + " 之后还有已结账区间，请先重开更晚的那一期");
            }
        }
        int rows = closeMapper.update(null, new LambdaUpdateWrapper<AccountClose>()
                .eq(AccountClose::getId, id)
                .eq(AccountClose::getStatus, AccountClose.STATUS_CLOSED)
                .set(AccountClose::getStatus, AccountClose.STATUS_REOPENED)
                .set(AccountClose::getReopenedBy, operator)
                .set(AccountClose::getReopenedAt, LocalDateTime.now())
                .set(AccountClose::getReopenReason, reason));
        if (rows == 0) {
            AccountClose latest = closeMapper.selectById(id);
            if (latest == null || latest.getStatus() == null
                    || latest.getStatus() != AccountClose.STATUS_REOPENED) {
                throw new BizException("反结账失败，请刷新后重试");
            }
        }
        return detail(id);
    }

    /** 导出：批次逐账户 17 列 CSV（BOM + UTF-8，不走 R&lt;T&gt;；M85 加预付退回列）。 */
    public byte[] export(Long id) {
        AccountCloseViews.Detail detail = detail(id);
        AccountCloseViews.Row close = detail.close();
        List<List<String>> lines = new ArrayList<>();
        lines.add(List.of("closeNo", "periodFrom", "periodTo", "accountCode", "accountName",
                "openingBalance", "inflow", "outflow", "closingBalance",
                "paidAmount", "receivedAmount", "expenseAmount", "transferIn", "transferOut",
                "prepaidAmount", "prepaidRefundAmount", "dayCount"));
        for (AccountCloseViews.Item item : detail.items()) {
            lines.add(List.of(close.closeNo(), close.periodFrom().toString(), close.periodTo().toString(),
                    nullToEmpty(item.accountCode()), nullToEmpty(item.accountName()),
                    money(item.openingBalance()), money(item.inflow()), money(item.outflow()),
                    money(item.closingBalance()), money(item.paidAmount()), money(item.receivedAmount()),
                    money(item.expenseAmount()), money(item.transferIn()), money(item.transferOut()),
                    money(item.prepaidAmount()), money(item.prepaidRefundAmount()),
                    String.valueOf(item.dayCount())));
        }
        return (CsvCodec.BOM + csvCodec.build(lines)).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- 内部 ----------

    private AccountClose requireClose(Long id) {
        AccountClose close = id == null ? null : closeMapper.selectById(id);
        if (close == null) {
            throw new BizException("结账批次不存在，请刷新后重试");
        }
        return close;
    }

    private List<PaymentAccount> enabledAccounts() {
        return accountMapper.selectList(new LambdaQueryWrapper<PaymentAccount>()
                .eq(PaymentAccount::getStatus, PaymentAccount.STATUS_ENABLED)
                .orderByAsc(PaymentAccount::getSortNo)
                .orderByAsc(PaymentAccount::getId));
    }

    /** 显式指定账户：去重保序、逐个必须存在；全部停用则拒绝（停用账户也允许显式结账）。 */
    private List<PaymentAccount> accountsOf(List<Long> ids) {
        Set<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                unique.add(id);
            }
        }
        if (unique.size() > MAX_ACCOUNTS) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "一次最多结 " + MAX_ACCOUNTS + " 个账户");
        }
        List<PaymentAccount> accounts = new ArrayList<>();
        boolean anyEnabled = false;
        for (Long id : unique) {
            PaymentAccount account = accountMapper.selectById(id);
            if (account == null) {
                throw new BizException("所选账户不存在，请刷新后重试");
            }
            if (account.getStatus() != null && account.getStatus() == PaymentAccount.STATUS_ENABLED) {
                anyEnabled = true;
            }
            accounts.add(account);
        }
        if (!accounts.isEmpty() && !anyEnabled) {
            throw new BizException("所选账户都已停用，请确认后重试");
        }
        return accounts;
    }

    /** 明细行 → 视图：实时重算每行期末与差异（账户已删则两者为 null，不报错）。 */
    private List<AccountCloseViews.Item> itemsOf(AccountCloseViews.Row close) {
        List<AccountCloseViews.Item> items = new ArrayList<>();
        for (AccountCloseItemRow cell : itemMapper.selectItems(close.id())) {
            BigDecimal live = null;
            BigDecimal variance = null;
            PaymentAccountRow row = cell.accountId() == null ? null : accountMapper.selectRow(cell.accountId());
            if (row != null) {
                live = accountService.rangeSummary(row, close.periodFrom(), close.periodTo()).closingBalance();
                variance = nz(cell.closingBalance()).subtract(live);
            }
            items.add(new AccountCloseViews.Item(cell.accountId(), cell.accountCode(), cell.accountName(),
                    nz(cell.openingBalance()), nz(cell.inflow()), nz(cell.outflow()),
                    nz(cell.closingBalance()), nz(cell.paidAmount()), nz(cell.receivedAmount()),
                    nz(cell.expenseAmount()), nz(cell.transferIn()), nz(cell.transferOut()),
                    nz(cell.prepaidAmount()), nz(cell.prepaidRefundAmount()),
                    (int) nzLong(cell.dayCount()), live, variance));
        }
        return items;
    }

    private static AccountCloseViews.Row toRow(AccountClose close) {
        int scope = close.getScope() == null ? AccountClose.SCOPE_ALL : close.getScope();
        int status = close.getStatus() == null ? AccountClose.STATUS_CLOSED : close.getStatus();
        return new AccountCloseViews.Row(close.getId(), close.getCloseNo(), close.getPeriodFrom(),
                close.getPeriodTo(), scope, AccountCloseViews.scopeLabelOf(scope),
                nzLong(close.getAccountCount()), status, AccountCloseViews.statusLabelOf(status),
                close.getCreatedBy(), close.getCreatedAt(), close.getReopenedBy(), close.getReopenedAt(),
                close.getReopenReason(), close.getRemark());
    }

    private static AccountCloseViews.Row toRow(AccountCloseRow row) {
        int scope = row.scope() == null ? AccountClose.SCOPE_ALL : row.scope();
        int status = row.status() == null ? AccountClose.STATUS_CLOSED : row.status();
        return new AccountCloseViews.Row(row.id(), row.closeNo(), row.periodFrom(), row.periodTo(),
                scope, AccountCloseViews.scopeLabelOf(scope), nzLong(row.accountCount()),
                status, AccountCloseViews.statusLabelOf(status), row.createdBy(), row.createdAt(),
                row.reopenedBy(), row.reopenedAt(), row.reopenReason(), row.remark());
    }

    /** 单号：{@code JS + yyyyMMdd + 6 位}，撞号顺延（最多试 20 次）。 */
    private String nextNo() {
        String prefix = AccountClose.NO_PREFIX + LocalDate.now().format(DAY);
        for (int seq = 1; seq <= MAX_NO_RETRY; seq++) {
            String no = prefix + String.format("%06d", seq);
            if (closeMapper.countNo(no) == 0) {
                return no;
            }
        }
        throw new BizException("结账单号生成失败，请稍后重试");
    }

    private static Integer normalizeStatus(String status) {
        String text = trimToNull(status);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return value == AccountClose.STATUS_CLOSED || value == AccountClose.STATUS_REOPENED
                    ? value : null;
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

    private static String limitText(String text, int max, String label) {
        String value = trimToNull(text);
        if (value != null && value.length() > max) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), label + "最多 " + max + " 字");
        }
        return value;
    }

    private static String money(BigDecimal value) {
        return nz(value).toPlainString();
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? zero() : value.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static long nzLong(Long value) {
        return value == null ? 0L : value;
    }

    private static long nzLong(Integer value) {
        return value == null ? 0L : value.longValue();
    }

    private static String trimToNull(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        return value.isEmpty() ? null : value;
    }
}
