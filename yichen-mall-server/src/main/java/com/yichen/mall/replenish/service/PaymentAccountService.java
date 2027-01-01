package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.replenish.dto.ExpenseViews;
import com.yichen.mall.replenish.dto.PayableViews;
import com.yichen.mall.replenish.dto.PaymentAccountRequests;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.entity.Payment;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.AccountCloseItemMapper;
import com.yichen.mall.replenish.mapper.AccountClosedUntilRow;
import com.yichen.mall.replenish.mapper.AccountFlowRow;
import com.yichen.mall.replenish.mapper.ClosedPeriodRow;
import com.yichen.mall.replenish.mapper.JournalDayRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import com.yichen.mall.replenish.mapper.PaymentAccountTotalsRow;
import com.yichen.mall.replenish.mapper.RangeBreakdownRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 付款账户与资金日记账（M72 起，M73 扩为四来源）。
 *
 * <p>七条硬规则：
 * <ol>
 *   <li><b>余额现算不落列</b>：{@code 期初 + Σ回款净额 − Σ有效付款 − Σ有效费用}，
 *       撤销付款 / 撤销费用 / 退款自动回加，不写反向流水、不做负数红冲；</li>
 *   <li><b>编码建后不可改</b>：留空自动 {@code AC+4 位}（先插后回写），手填不得占用该号段；</li>
 *   <li><b>名称同店唯一</b>、银行类型必须填开户行（项目惯例：唯一性现查，不建带 deleted 的唯一键）；</li>
 *   <li><b>一渠道一账户</b>：{@code channelCode} 只能取 mock / wechat / alipay，
 *       同店同渠道只能绑一个账户（归户要可判定，多账户同渠道就归不了）；</li>
 *   <li><b>停用不影响历史</b>：只是不能再选进新付款单、不再接收新回款，已发生的照常统计；</li>
 *   <li><b>流水含已撤销行</b>，区间 {@code [from, to+1)} 左闭右开；</li>
 *   <li><b>不校验余额不足</b>：付款与费用都是已发生的财务事实，负余额由页面提示。</li>
 * </ol>
 */
@Service
public class PaymentAccountService {

    private static final int MAX_NAME = 64;
    private static final int MAX_CODE = 32;
    private static final int MAX_BANK = 64;
    private static final int MAX_ACCOUNT_NO = 64;
    private static final int MAX_REMARK = 200;
    private static final int MAX_KEYWORD = 32;
    private static final long DEFAULT_PAGE_SIZE = 20;
    /** 单页上限 50（比全局 100 更紧：一行要带聚合余额，别一次拉全表）。 */
    private static final long MAX_PAGE_SIZE = 50;
    private static final int RECENT_FLOWS = 10;
    private static final LocalDate EPOCH = LocalDate.of(1970, 1, 1);
    /** 日记账区间上限：一次最多画一年，防止误传把页面撑爆。 */
    private static final int MAX_JOURNAL_DAYS = 366;

    /** 可绑定渠道：与 {@code PayChannelType} 的 code 保持一致（server 不反向引用 payment 模块）。 */
    private static final Set<String> CHANNELS = Set.of("mock", "wechat", "alipay");

    /** 自动号段：{@code AC + 数字}，手填不得占用（同 M44 的 SP 号段做法）。 */
    private static final Pattern AUTO_SEGMENT = Pattern.compile("^AC\\d+$");
    private static final Pattern MANUAL_CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,31}$");

    private final PaymentAccountMapper accountMapper;
    /** 已结账区间（M75）：日记账打 closed、算锚点与快照差异；列表批量取「结到哪天」的截止日。 */
    private final AccountCloseItemMapper closeItemMapper;

    public PaymentAccountService(PaymentAccountMapper accountMapper, AccountCloseItemMapper closeItemMapper) {
        this.accountMapper = accountMapper;
        this.closeItemMapper = closeItemMapper;
    }

    // ---------- 读 ----------

    /** 账户列表：全店 KPI + 分页账户行（四来源余额在同一 SQL 里聚合）。 */
    public PaymentAccountViews.ListView list(String days, String keyword, String status,
                                             long pageNo, long pageSize) {
        int range = normalizeDays(days);
        String kw = normalizeKeyword(keyword);
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        long total = accountMapper.countRows(kw, st);
        long offset = (pn - 1) * ps;
        Map<Long, LocalDate> closedUntil = closedUntilMap();
        List<PaymentAccountViews.Row> rows = new ArrayList<>();
        for (PaymentAccountRow row : accountMapper.selectRows(kw, st, offset, ps)) {
            rows.add(toRow(row, closedUntil.get(row.id())));
        }
        PaymentAccountTotalsRow totals = accountMapper.selectTotals();
        LocalDate today = LocalDate.now();
        LocalDate fromDate = today.minusDays(range - 1L);
        LocalDateTime from = fromDate.atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay();
        BigDecimal windowPaid = nz(accountMapper.selectWindowPaid(from, to));
        BigDecimal windowReceived = nz(accountMapper.selectWindowReceived(from, to));
        BigDecimal windowExpense = nz(accountMapper.selectWindowExpense(fromDate, today.plusDays(1)));
        BigDecimal windowTransferIn = nz(accountMapper.selectWindowTransferIn(fromDate, today.plusDays(1)));
        BigDecimal windowTransferOut = nz(accountMapper.selectWindowTransferOut(fromDate, today.plusDays(1)));
        BigDecimal shopReceived = totals == null ? BigDecimal.ZERO : nz(totals.shopReceivedTotal());
        BigDecimal received = totals == null ? BigDecimal.ZERO : nz(totals.receivedTotal());
        PaymentAccountViews.Totals kpi = new PaymentAccountViews.Totals(range,
                PaymentAccountViews.daysLabel(range),
                totals == null ? 0 : nzLong(totals.accountCount()),
                totals == null ? 0 : nzLong(totals.enabledCount()),
                totals == null ? BigDecimal.ZERO : nz(totals.balanceTotal()),
                totals == null ? BigDecimal.ZERO : nz(totals.paidTotal()),
                totals == null ? BigDecimal.ZERO : nz(totals.shopPaidTotal()),
                received,
                totals == null ? BigDecimal.ZERO : nz(totals.expenseTotal()),
                shopReceived,
                shopReceived.subtract(received),
                windowReceived,
                windowPaid,
                windowExpense,
                windowTransferIn,
                windowTransferOut,
                windowReceived.add(windowTransferIn).subtract(windowPaid).subtract(windowExpense)
                        .subtract(windowTransferOut));
        return new PaymentAccountViews.ListView(pn, ps, total, kpi, rows);
    }

    /** 账户详情：账户行 + 最近 10 笔流水（四来源、含已撤销）。 */
    public PaymentAccountViews.Detail detail(Long id) {
        PaymentAccountRow row = requireRow(id);
        LocalDate from = row.openingDate() == null ? EPOCH : row.openingDate();
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = LocalDate.now().plusDays(1).atStartOfDay();
        List<PaymentAccountViews.Flow> flows = new ArrayList<>();
        for (AccountFlowRow flow : accountMapper.selectFlows(row.id(), start, end, null, 0, RECENT_FLOWS)) {
            flows.add(toFlow(flow));
        }
        return new PaymentAccountViews.Detail(toRow(row, closedUntilOf(row.id())), flows);
    }

    /** 账户流水：三来源合并、含已撤销，区间 {@code [from, to+1)}；{@code source} 可选过滤。 */
    public PaymentAccountViews.FlowList flows(Long id, String fromText, String toText, String source,
                                               long pageNo, long pageSize) {
        PaymentAccountRow row = requireRow(id);
        LocalDate from = parseDate(fromText);
        LocalDate to = parseDate(toText);
        if (from == null) {
            from = row.openingDate() == null ? EPOCH : row.openingDate();
        }
        if (to == null) {
            to = LocalDate.now();
        }
        if (to.isBefore(from)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "结束日期不能早于开始日期");
        }
        Integer src = normalizeSource(source);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        long total = accountMapper.countFlows(row.id(), start, end, src);
        long offset = (pn - 1) * ps;
        List<PaymentAccountViews.Flow> flows = new ArrayList<>();
        for (AccountFlowRow flow : accountMapper.selectFlows(row.id(), start, end, src, offset, ps)) {
            flows.add(toFlow(flow));
        }
        return new PaymentAccountViews.FlowList(row.id(), from, to, nz(row.balance()), nz(row.paidAmount()),
                nz(row.receivedAmount()), nz(row.expenseAmount()), nz(row.transferInAmount()),
                nz(row.transferOutAmount()), nz(row.prepaidAmount()), nz(row.refundedAmount()),
                pn, ps, total, flows);
    }

    /**
     * 资金日记账：区间逐日的日初 / 流入 / 流出 / 日末 + 区间合计。
     *
     * <p>日初 = 账户期初余额 + 区间之前（含期初日）的净流量累计；区间内没发生额的日期补零行，
     * 区间不许断档。区间最长 {@value #MAX_JOURNAL_DAYS} 天。
     */
    public PaymentAccountViews.Journal journal(Long id, String fromText, String toText) {
        PaymentAccountRow row = requireRow(id);
        LocalDate base = row.openingDate() == null ? EPOCH : row.openingDate();
        LocalDate today = LocalDate.now();
        LocalDate from = parseDate(fromText);
        LocalDate to = parseDate(toText);
        if (from == null) {
            from = today.minusDays(29);
        }
        if (to == null) {
            to = today;
        }
        if (to.isBefore(from)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "结束日期不能早于开始日期");
        }
        if (from.isBefore(base)) {
            from = base;
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_JOURNAL_DAYS) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "日记账区间不能超过 " + MAX_JOURNAL_DAYS + " 天");
        }
        List<ClosedPeriodRow> periods = closedPeriodsOf(row.id());
        // 锚点：已结账区间末日的快照期末，供次日日初使用（跨期退款不改写历史，链条从这里重新起算）
        Map<LocalDate, BigDecimal> anchors = new HashMap<>();
        LocalDate closedUntil = null;
        for (ClosedPeriodRow period : periods) {
            anchors.put(period.periodTo(), nz(period.closingBalance()));
            closedUntil = period.periodTo();
        }
        Map<LocalDate, JournalDayRow> byDay = new LinkedHashMap<>();
        for (JournalDayRow day : accountMapper.selectDailyFlows(row.id(), base, to.plusDays(1))) {
            byDay.put(day.day(), day);
        }
        BigDecimal balance = nz(row.openingBalance());
        for (LocalDate cursor = base; cursor.isBefore(from); cursor = cursor.plusDays(1)) {
            balance = anchored(balance, anchors, cursor);
            balance = balance.add(dayNet(byDay.get(cursor)));
        }
        BigDecimal openingBalance = balance;
        BigDecimal inflowTotal = BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal outflowTotal = inflowTotal;
        BigDecimal snapshotClosing = null;
        BigDecimal closingVariance = null;
        List<PaymentAccountViews.JournalDay> days = new ArrayList<>();
        for (LocalDate cursor = from; !cursor.isAfter(to); cursor = cursor.plusDays(1)) {
            balance = anchored(balance, anchors, cursor);
            JournalDayRow day = byDay.get(cursor);
            BigDecimal inflow = day == null ? zero() : nz(day.inflow());
            BigDecimal outflow = day == null ? zero() : nz(day.outflow());
            BigDecimal closing = balance.add(inflow).subtract(outflow);
            BigDecimal snapshot = anchors.get(cursor);
            BigDecimal variance = snapshot == null ? null : snapshot.subtract(closing);
            if (snapshot != null) {
                snapshotClosing = snapshot;
                closingVariance = variance;
            }
            days.add(new PaymentAccountViews.JournalDay(cursor, balance, inflow, outflow, closing,
                    closedOn(periods, cursor), snapshot, variance));
            balance = closing;
            inflowTotal = inflowTotal.add(inflow);
            outflowTotal = outflowTotal.add(outflow);
        }
        return new PaymentAccountViews.Journal(row.id(), row.name(), from, to, openingBalance,
                inflowTotal, outflowTotal, inflowTotal.subtract(outflowTotal), balance, days,
                closedUntil, snapshotClosing, closingVariance);
    }

    /**
     * 区间摘要（M75）：结账快照的唯一取数入口，与日记账共用同一份逐日聚合。
     *
     * <p>{@code from} 早于账户期初时从期初起算（期初日之前不存在的账不该被算成本）；
     * {@code to} 晚于今天不额外拦——调用方（结账）自己不允许结未来。
     */
    public PaymentAccountViews.RangeSummary rangeSummary(PaymentAccountRow row, LocalDate from, LocalDate to) {
        LocalDate base = row.openingDate() == null ? EPOCH : row.openingDate();
        LocalDate start = from.isBefore(base) ? base : from;
        Map<LocalDate, ClosedPeriodRow> closedByEnd = new HashMap<>();
        for (ClosedPeriodRow period : closedPeriodsOf(row.id())) {
            closedByEnd.put(period.periodTo(), period);
        }
        Map<LocalDate, JournalDayRow> byDay = new LinkedHashMap<>();
        for (JournalDayRow day : accountMapper.selectDailyFlows(row.id(), base, to.plusDays(1))) {
            byDay.put(day.day(), day);
        }
        BigDecimal balance = nz(row.openingBalance());
        for (LocalDate cursor = base; cursor.isBefore(start); cursor = cursor.plusDays(1)) {
            // 区间开始前的已结账末日：那一天的流水已被快照吸收，日初直接取快照期末（不能再加一遍当日流水）
            ClosedPeriodRow anchor = closedByEnd.get(cursor);
            if (anchor != null) {
                balance = nz(anchor.closingBalance());
                continue;
            }
            balance = balance.add(dayNet(byDay.get(cursor)));
        }
        BigDecimal opening = balance;
        BigDecimal inflow = zero();
        BigDecimal outflow = zero();
        for (LocalDate cursor = start; !cursor.isAfter(to); cursor = cursor.plusDays(1)) {
            // 区间内一律实时累加、不套锚点：跨期改动必须如实反映在期末里，差异由调用方与快照相减得出
            JournalDayRow day = byDay.get(cursor);
            BigDecimal in = day == null ? zero() : nz(day.inflow());
            BigDecimal out = day == null ? zero() : nz(day.outflow());
            inflow = inflow.add(in);
            outflow = outflow.add(out);
            balance = balance.add(in).subtract(out);
        }
        BigDecimal received = zero();
        BigDecimal paid = zero();
        BigDecimal expense = zero();
        BigDecimal transferIn = zero();
        BigDecimal transferOut = zero();
        BigDecimal prepaid = zero();
        BigDecimal refunded = zero();
        for (RangeBreakdownRow cell : accountMapper.selectRangeBreakdown(row.id(),
                start.atStartOfDay(), to.plusDays(1).atStartOfDay(), start, to.plusDays(1))) {
            if (cell.source() == null) {
                continue;
            }
            BigDecimal amount = nz(cell.amount());
            switch (cell.source()) {
                case 1 -> received = amount;
                case 2 -> paid = amount;
                case 3 -> expense = amount;
                case 4 -> transferIn = amount;
                case 5 -> transferOut = amount;
                case 6 -> prepaid = amount;
                case 7 -> refunded = amount;
                default -> {
                }
            }
        }
        int dayCount = (int) ChronoUnit.DAYS.between(start, to) + 1;
        return new PaymentAccountViews.RangeSummary(row.id(), start, to, opening, inflow, outflow, balance,
                received, paid, expense, transferIn, transferOut, prepaid, refunded, dayCount);
    }

    /** 某账户已结账覆盖的最远日期；从未结账返回 null（列表/详情/日记账共用）。 */
    public LocalDate closedUntilOf(Long accountId) {
        LocalDate last = null;
        for (ClosedPeriodRow period : closedPeriodsOf(accountId)) {
            last = period.periodTo();
        }
        return last;
    }

    /**
     * 付款登记用：账户必须存在且在启用，返回实体供落快照。
     */
    public PaymentAccount requireEnabled(Long accountId) {
        PaymentAccount account = accountId == null ? null : accountMapper.selectById(accountId);
        if (account == null) {
            throw new BizException("付款账户不存在，请刷新后重试");
        }
        if (account.getStatus() == null || account.getStatus() != PaymentAccount.STATUS_ENABLED) {
            throw new BizException("付款账户「" + account.getName() + "」已停用，请换一个账户");
        }
        return account;
    }

    /**
     * 回款归户：按渠道找启用账户（{@code channel_code}），返回 id + 名称快照；没绑返回 null。
     *
     * <p>只给支付成功链路用：解析不到就跳过（未归户），<b>绝不阻断支付</b>。
     */
    public AccountChannelBinding resolveByChannel(String channelCode) {
        String channel = trimToNull(channelCode);
        if (channel == null) {
            return null;
        }
        // 渠道码统一小写（写路径已归一，读路径再兜一次，避免大小写导致「回款未归户」）
        channel = channel.toLowerCase(java.util.Locale.ROOT);
        com.yichen.mall.replenish.mapper.AccountChannelRow row = accountMapper.selectByChannel(channel);
        return row == null ? null : new AccountChannelBinding(row.accountId(), row.accountName());
    }

    /** 归户结果（id + 名称快照），只有支付链路与日记账用得到。 */
    public record AccountChannelBinding(Long accountId, String accountName) {
    }

    // ---------- 写 ----------

    /** 建账户：校验 → 插入 → 按 id 回写编码（0 行回查兜底，同 M44 商品编码）。 */
    @Transactional(rollbackFor = Exception.class)
    public PaymentAccountViews.Row create(PaymentAccountRequests.Save request) {
        String name = trimToNull(request.name());
        if (name == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写账户名称");
        }
        if (name.length() > MAX_NAME) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账户名称最多 " + MAX_NAME + " 字");
        }
        assertNameAvailable(name, null);
        int type = normalizeType(request.type());
        String bankName = validateBankName(type, request.bankName());
        String accountNo = trimToNull(request.accountNo());
        if (accountNo != null && accountNo.length() > MAX_ACCOUNT_NO) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账号最多 " + MAX_ACCOUNT_NO + " 字");
        }
        String channelCode = normalizeChannel(request.channelCode(), null);
        BigDecimal opening = normalizeMoney(request.openingBalance());
        LocalDate openingDate = validateOpeningDate(request.openingDate());
        int sortNo = request.sortNo() == null ? 0 : request.sortNo();
        String remark = trimToNull(request.remark());

        String manualCode = normalizeManualCode(request.code());
        if (manualCode != null) {
            assertCodeAvailable(manualCode, null);
        }

        PaymentAccount account = new PaymentAccount();
        account.setCode(manualCode);
        account.setName(name);
        account.setType(type);
        account.setBankName(bankName);
        account.setAccountNo(accountNo);
        account.setChannelCode(channelCode);
        account.setOpeningBalance(opening);
        account.setOpeningDate(openingDate);
        account.setStatus(PaymentAccount.STATUS_ENABLED);
        account.setSortNo(sortNo);
        account.setRemark(remark);
        account.setTenantId(TenantContext.getTenantId());
        accountMapper.insert(account);

        if (manualCode == null) {
            String code = PaymentAccount.CODE_PREFIX + String.format("%04d", account.getId());
            accountMapper.backfillCode(account.getId(), code);
        }
        return toRow(requireRow(account.getId()), closedUntilOf(account.getId()));
    }

    /**
     * 编辑账户：编码不可改；可空字段清空必须走 {@code set()}（{@code updateById} 会跳过 null，
     * 清空开户行/账号/渠道/期初日期写不进去）。
     */
    @Transactional(rollbackFor = Exception.class)
    public PaymentAccountViews.Row update(Long id, PaymentAccountRequests.Save request) {
        PaymentAccount existing = id == null ? null : accountMapper.selectById(id);
        if (existing == null) {
            throw new BizException("付款账户不存在，请刷新后重试");
        }
        String name = trimToNull(request.name());
        if (name == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写账户名称");
        }
        if (name.length() > MAX_NAME) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账户名称最多 " + MAX_NAME + " 字");
        }
        assertNameAvailable(name, id);
        int type = normalizeType(request.type());
        String bankName = validateBankName(type, request.bankName());
        String accountNo = trimToNull(request.accountNo());
        if (accountNo != null && accountNo.length() > MAX_ACCOUNT_NO) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账号最多 " + MAX_ACCOUNT_NO + " 字");
        }
        String channelCode = normalizeChannel(request.channelCode(), id);
        BigDecimal opening = normalizeMoney(request.openingBalance());
        LocalDate openingDate = validateOpeningDate(request.openingDate());
        int sortNo = request.sortNo() == null ? 0 : request.sortNo();
        String remark = trimToNull(request.remark());

        accountMapper.update(null, new LambdaUpdateWrapper<PaymentAccount>()
                .eq(PaymentAccount::getId, id)
                .set(PaymentAccount::getName, name)
                .set(PaymentAccount::getType, type)
                .set(PaymentAccount::getBankName, bankName)
                .set(PaymentAccount::getAccountNo, accountNo)
                .set(PaymentAccount::getChannelCode, channelCode)
                .set(PaymentAccount::getOpeningBalance, opening)
                .set(PaymentAccount::getOpeningDate, openingDate)
                .set(PaymentAccount::getSortNo, sortNo)
                .set(PaymentAccount::getRemark, remark));
        return toRow(requireRow(id), closedUntilOf(id));
    }

    /** 启停：条件更新，重复设置幂等返回当前行。 */
    @Transactional(rollbackFor = Exception.class)
    public PaymentAccountViews.Row changeStatus(Long id, PaymentAccountRequests.Status request) {
        PaymentAccount existing = id == null ? null : accountMapper.selectById(id);
        if (existing == null) {
            throw new BizException("付款账户不存在，请刷新后重试");
        }
        int target = request.status() == null ? PaymentAccount.STATUS_ENABLED : request.status();
        accountMapper.update(null, new LambdaUpdateWrapper<PaymentAccount>()
                .eq(PaymentAccount::getId, id)
                .set(PaymentAccount::getStatus, target));
        return toRow(requireRow(id), closedUntilOf(id));
    }

    // ---------- 内部 ----------

    /** 已结账区间（status = 1，按 period_to 升序）；重开的批次不算。 */
    private List<ClosedPeriodRow> closedPeriodsOf(Long accountId) {
        List<ClosedPeriodRow> periods = closeItemMapper.selectClosedPeriods(accountId);
        return periods == null ? List.of() : periods;
    }

    /** 列表用：一次查出全店各账户的已结账截止日。 */
    private Map<Long, LocalDate> closedUntilMap() {
        Map<Long, LocalDate> map = new HashMap<>();
        for (AccountClosedUntilRow cell : closeItemMapper.selectClosedUntilByAccount()) {
            if (cell.accountId() != null) {
                map.put(cell.accountId(), cell.closedUntil());
            }
        }
        return map;
    }

    /** 该日是否落在某条已结账区间内（两端都含）。 */
    private static boolean closedOn(List<ClosedPeriodRow> periods, LocalDate day) {
        for (ClosedPeriodRow period : periods) {
            if (!day.isBefore(period.periodFrom()) && !day.isAfter(period.periodTo())) {
                return true;
            }
        }
        return false;
    }

    /** 若前一天是已结账区间末日，则今天日初 = 快照期末（锚点，截断跨期退款带来的历史漂移）。 */
    private static BigDecimal anchored(BigDecimal balance, Map<LocalDate, BigDecimal> anchors, LocalDate day) {
        BigDecimal anchor = anchors.get(day.minusDays(1));
        return anchor == null ? balance : anchor;
    }

    private PaymentAccountRow requireRow(Long id) {
        PaymentAccountRow row = id == null ? null : accountMapper.selectRow(id);
        if (row == null) {
            throw new BizException("付款账户不存在，请刷新后重试");
        }
        return row;
    }

    private void assertNameAvailable(String name, Long excludeId) {
        long used = accountMapper.selectCount(new LambdaQueryWrapper<PaymentAccount>()
                .eq(PaymentAccount::getName, name)
                .ne(excludeId != null, PaymentAccount::getId, excludeId));
        if (used > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账户名称已存在：" + name);
        }
    }

    private void assertCodeAvailable(String code, Long excludeId) {
        long used = accountMapper.selectCount(new LambdaQueryWrapper<PaymentAccount>()
                .eq(PaymentAccount::getCode, code)
                .ne(excludeId != null, PaymentAccount::getId, excludeId));
        if (used > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账户编码已存在：" + code);
        }
    }

    /** 手填编码：统一转大写、禁止占用 {@code AC+数字} 自动号段（{@code AC0001} 也算）。 */
    private String normalizeManualCode(String code) {
        String text = trimToNull(code);
        if (text == null) {
            return null;
        }
        String upper = text.toUpperCase();
        if (upper.length() > MAX_CODE) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账户编码最多 " + MAX_CODE + " 字");
        }
        if (AUTO_SEGMENT.matcher(upper).matches()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "账户编码不能占用 AC+数字 自动号段：" + upper);
        }
        if (!MANUAL_CODE.matcher(upper).matches()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "账户编码只能用字母、数字、下划线和短横线");
        }
        return upper;
    }

    private int normalizeType(Integer type) {
        if (type == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择账户类型");
        }
        if (type < PaymentAccount.TYPE_BANK || type > PaymentAccount.TYPE_THIRD) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "账户类型只能是 1 / 2 / 3");
        }
        return type;
    }

    /**
     * 渠道校验（M73）：空 = 不接收回款；只认 mock / wechat / alipay（小写）；
     * 同店同渠道只能绑一个账户（归户必须可判定）。
     */
    private String normalizeChannel(String channelCode, Long excludeId) {
        String text = trimToNull(channelCode);
        if (text == null) {
            return null;
        }
        String channel = text.toLowerCase();
        if (!CHANNELS.contains(channel)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "收款渠道只能是 mock / wechat / alipay");
        }
        if (accountMapper.countByChannel(channel, excludeId) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "渠道「" + PaymentAccountViews.channelLabelOf(channel) + "」已绑定其它账户");
        }
        return channel;
    }

    /** 银行类型必须填开户行；现金/第三方传了也不留（避免「现金账户写着某银行」）。 */
    private String validateBankName(int type, String bankName) {
        String text = trimToNull(bankName);
        if (text != null && text.length() > MAX_BANK) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "开户行最多 " + MAX_BANK + " 字");
        }
        if (type != PaymentAccount.TYPE_BANK) {
            return null;
        }
        if (text == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "银行账户请填写开户行");
        }
        return text;
    }

    private LocalDate validateOpeningDate(LocalDate openingDate) {
        if (openingDate != null && openingDate.isAfter(LocalDate.now())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "期初日期不能晚于今天");
        }
        return openingDate;
    }

    private static BigDecimal normalizeMoney(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
        }
        if (value.stripTrailingZeros().scale() > PurchaseAmounts.MONEY_SCALE) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "期初余额最多两位小数");
        }
        if (value.abs().compareTo(new BigDecimal("99999999.99")) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "期初余额不能小于 -99999999.99");
        }
        return value.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private int normalizeDays(String days) {
        String text = trimToNull(days);
        if (text == null) {
            return 30;
        }
        try {
            int value = Integer.parseInt(text);
            return value == 30 || value == 90 || value == 180 ? value : 30;
        } catch (NumberFormatException ex) {
            return 30;
        }
    }

    private static Integer normalizeStatus(String status) {
        String text = trimToNull(status);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return value == PaymentAccount.STATUS_ENABLED || value == PaymentAccount.STATUS_DISABLED
                    ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 流水来源过滤：只认 1 / 2 / 3，其它值当作不过滤（与 sort 未知值回落同一风格）。 */
    private static Integer normalizeSource(String source) {
        String text = trimToNull(source);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            // 6 是结账快照内部用的「预付支出」编号（selectRangeBreakdown 专用），流水层不出现
            return value >= AccountFlowRow.SOURCE_RECEIPT
                    && value <= AccountFlowRow.SOURCE_PREPAYMENT_REFUND && value != 6
                    ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String normalizeKeyword(String keyword) {
        String text = trimToNull(keyword);
        if (text == null) {
            return null;
        }
        if (text.length() > MAX_KEYWORD) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "关键词最多 " + MAX_KEYWORD + " 字");
        }
        return text;
    }

    /** 日期解析唯一入口：Controller 收 {@code String}，非法一律「日期格式不正确」（同 M60 的 500 坑）。 */
    static LocalDate parseDate(String text) {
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

    private PaymentAccountViews.Row toRow(PaymentAccountRow row, LocalDate closedUntil) {
        int type = row.type() == null ? PaymentAccount.TYPE_BANK : row.type();
        int status = row.status() == null ? PaymentAccount.STATUS_ENABLED : row.status();
        return new PaymentAccountViews.Row(row.id(), row.code(), row.name(), type,
                PaymentAccountViews.typeLabelOf(type), row.bankName(),
                PaymentAccountViews.maskAccountNo(row.accountNo()), row.channelCode(),
                PaymentAccountViews.channelLabelOf(row.channelCode()),
                nz(row.openingBalance()), row.openingDate(), nz(row.paidAmount()), nz(row.receivedAmount()),
                nz(row.expenseAmount()), nz(row.transferInAmount()), nz(row.transferOutAmount()),
                nz(row.prepaidAmount()), nz(row.refundedAmount()), nz(row.balance()),
                nzLong(row.paymentCount()),
                status, PaymentAccountViews.statusLabelOf(status), row.sortNo(), row.remark(), closedUntil);
    }

    /** 流水行 → 视图：{@code methodLabel} 按来源解释（付款方式 / 费用科目 / 回款渠道）。 */
    private static PaymentAccountViews.Flow toFlow(AccountFlowRow row) {
        int source = row.source() == null ? AccountFlowRow.SOURCE_PAYMENT : row.source();
        int status = row.status() == null ? Payment.ACTIVE : row.status();
        int direction = row.direction() == null ? AccountFlowRow.DIRECTION_OUT : row.direction();
        String methodLabel = switch (source) {
            case AccountFlowRow.SOURCE_RECEIPT -> PaymentAccountViews.channelLabelOf(row.channel());
            case AccountFlowRow.SOURCE_EXPENSE -> row.method() == null ? "其他"
                    : ExpenseViews.categoryLabelOf(row.method());
            case AccountFlowRow.SOURCE_TRANSFER -> null;
            default -> {
                int method = row.method() == null ? Payment.METHOD_TRANSFER : row.method();
                yield PayableViews.methodLabelOf(method);
            }
        };
        return new PaymentAccountViews.Flow(source, sourceLabelOf(source), direction,
                direction == AccountFlowRow.DIRECTION_IN ? "流入" : "流出",
                row.refId(), row.refNo(), row.occurredAt(), nz(row.amount()), row.partyId(), row.partyName(),
                row.method(), methodLabel, row.channel(), status, PaymentAccountViews.flowStatusLabelOf(status),
                row.voidedAt(), row.voidReason(), row.remark(), (int) nzLong(row.itemCount()),
                // M72 契约的两个别名：付款行的 paymentId / supplierName 保留，前端与老 e2e 继续可用
                source == AccountFlowRow.SOURCE_PAYMENT ? row.refId() : null,
                source == AccountFlowRow.SOURCE_PAYMENT ? row.partyName() : null);
    }

    static String sourceLabelOf(int source) {
        return switch (source) {
            case AccountFlowRow.SOURCE_RECEIPT -> "销售回款";
            case AccountFlowRow.SOURCE_EXPENSE -> "费用支出";
            case AccountFlowRow.SOURCE_TRANSFER -> "账户调拨";
            case AccountFlowRow.SOURCE_PREPAYMENT -> "预付支出";
            case AccountFlowRow.SOURCE_PREPAYMENT_REFUND -> "预付退回";
            default -> "采购付款";
        };
    }

    private static BigDecimal dayNet(JournalDayRow day) {
        if (day == null) {
            return zero();
        }
        return nz(day.inflow()).subtract(nz(day.outflow()));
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

    private static String trimToNull(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        return value.isEmpty() ? null : value;
    }
}
