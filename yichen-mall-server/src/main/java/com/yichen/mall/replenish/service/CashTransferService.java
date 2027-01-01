package com.yichen.mall.replenish.service;

import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.replenish.dto.CashTransferRequests;
import com.yichen.mall.replenish.dto.CashTransferViews;
import com.yichen.mall.replenish.entity.CashTransfer;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.CashTransferMapper;
import com.yichen.mall.replenish.mapper.CashTransferRow;
import com.yichen.mall.replenish.mapper.CashTransferTotalsRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 账户间转账 / 资金调拨（M74）：资金账户的第五条腿（内部搬钱）。
 *
 * <p>六条硬规则：
 * <ol>
 *   <li><b>一张单覆盖双边</b>：转出减、转入增，落库只有一行；两边余额由账户 SQL 的两个派生表
 *       各自聚合，因此 {@code Σ有效转入 = Σ有效转出}，<b>全店余额合计不变</b>；</li>
 *   <li><b>转出与转入不能是同一账户</b>（搬给自己没有业务含义，且会让派生表一笔算两次）；</li>
 *   <li><b>两侧账户都必须存在且启用</b>——转账是新的资金动作，停用账户不再收付（同 M72）；</li>
 *   <li><b>金额必须 &gt; 0、最多两位小数</b>（超两位直接拒绝不四舍五入，同 M61 成本价 / M73 费用）、
 *       {@code ≤ 99999999.99}；</li>
 *   <li><b>不拦余额不足</b>：钱已经转出去了是事实，负余额由页面标红（同 M72 付款、M73 费用）；</li>
 *   <li><b>撤销只置状态</b>：{@code 0 → 1} 条件更新，不删行、不写反向流水，两边余额随过滤自动回补；
 *       重复撤销幂等返回当前单。已撤销不可编辑（本版不提供编辑端点）。</li>
 * </ol>
 *
 * <p><b>费率与手续费不挂在转账上</b>：提现费本质是支出，另登一张费用单（设计 §二）。
 * 单号 {@code ZZ + yyyyMMdd + 6 位当日序号}，撞号现查顺延（不建带 deleted 的唯一键）。
 */
@Service
public class CashTransferService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int MAX_HANDLER = 32;
    private static final int MAX_REMARK = 200;
    private static final int MAX_VOID_REASON = 100;
    private static final int MAX_KEYWORD = 32;
    private static final long DEFAULT_PAGE_SIZE = 20;
    private static final long MAX_PAGE_SIZE = 100;
    private static final int MAX_NO_RETRY = 20;
    private static final int DEFAULT_RANGE_DAYS = 30;
    /** 列表区间上限：一次最多看 366 天，防止误传把库扫穿。 */
    private static final int MAX_RANGE_DAYS = 366;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999.99");

    private final CashTransferMapper transferMapper;
    private final PaymentAccountMapper accountMapper;
    /** 结账锁定（M75）：转账要改两个账户的余额，所以两侧都要未结账。 */
    private final AccountLockGuard lockGuard;

    public CashTransferService(CashTransferMapper transferMapper, PaymentAccountMapper accountMapper,
                               AccountLockGuard lockGuard) {
        this.transferMapper = transferMapper;
        this.accountMapper = accountMapper;
        this.lockGuard = lockGuard;
    }

    // ---------- 读 ----------

    /** 转账列表：区间 + 关键词（单号/经办人/备注/两账户名）+ 转出/转入账户 / 状态筛选。 */
    public CashTransferViews.ListView list(String fromText, String toText, String keyword,
                                           Long fromAccountId, Long toAccountId, String status,
                                           long pageNo, long pageSize) {
        LocalDate today = LocalDate.now();
        LocalDate from = parseDate(fromText, today.minusDays(DEFAULT_RANGE_DAYS - 1L));
        LocalDate to = parseDate(toText, today);
        assertRange(from, to);
        String kw = normalizeKeyword(keyword);
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        LocalDate toExclusive = to.plusDays(1);
        long total = transferMapper.countRows(from, toExclusive, kw, fromAccountId, toAccountId, st);
        long offset = (pn - 1) * ps;
        List<CashTransferViews.Row> rows = new ArrayList<>();
        for (CashTransferRow row
                : transferMapper.selectRows(from, toExclusive, kw, fromAccountId, toAccountId, st, offset, ps)) {
            rows.add(toRow(row));
        }
        CashTransferTotalsRow totals = transferMapper.selectTotals(from, toExclusive);
        CashTransferViews.Totals kpi = new CashTransferViews.Totals(from, to,
                totals == null ? zero() : nz(totals.turnedOut()),
                totals == null ? zero() : nz(totals.turnedIn()),
                totals == null ? 0L : nzLong(totals.transferCount()),
                totals == null ? 0L : nzLong(totals.voidedCount()));
        return new CashTransferViews.ListView(pn, ps, total, kpi, rows);
    }

    /** 转账详情：单 + 两侧账户当前余额（账户已删则给 null，不报错——历史单要能打开）。 */
    public CashTransferViews.Detail detail(Long id) {
        CashTransferRow row = requireRow(id);
        return new CashTransferViews.Detail(toRow(row), balanceOf(row.fromAccountId()),
                balanceOf(row.toAccountId()));
    }

    // ---------- 写 ----------

    /** 新建转账：校验 → 生成单号 → 插入（两侧账户名落快照）。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.FINANCE, action = "cash.transfer", name = "账户转账",
            targetType = "account")
    public CashTransferViews.Row create(CashTransferRequests.Save request) {
        BigDecimal amount = normalizeAmount(request.amount());
        PaymentAccount from = requireAccount(request.fromAccountId(), "转出账户");
        PaymentAccount to = requireAccount(request.toAccountId(), "转入账户");
        if (from.getId().equals(to.getId())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "转出账户与转入账户不能相同");
        }
        LocalDate transferDate = requireDate(request.transferDate());
        lockGuard.requireOpen(from.getId(), from.getName(), transferDate);
        lockGuard.requireOpen(to.getId(), to.getName(), transferDate);
        String handler = limitText(request.handler(), MAX_HANDLER, "经办人");
        String remark = limitText(request.remark(), MAX_REMARK, "备注");

        CashTransfer transfer = new CashTransfer();
        transfer.setTransferNo(nextNo());
        transfer.setFromAccountId(from.getId());
        transfer.setFromAccountName(from.getName());
        transfer.setToAccountId(to.getId());
        transfer.setToAccountName(to.getName());
        transfer.setAmount(amount);
        transfer.setTransferDate(transferDate);
        transfer.setHandler(handler);
        transfer.setStatus(CashTransfer.ACTIVE);
        transfer.setRemark(remark);
        transfer.setTenantId(TenantContext.getTenantId());
        transferMapper.insert(transfer);
        AuditContext.summary("转账 " + amount.toPlainString() + " 元：" + from.getName() + " → " + to.getName());
        AuditContext.target(transfer.getId(), transfer.getTransferNo());
        AuditContext.detail("transferDate", transferDate);
        AuditContext.detail("amount", amount.toPlainString());
        AuditContext.detail("fromAccount", from.getName());
        AuditContext.detail("toAccount", to.getName());
        return toRow(requireRow(transfer.getId()));
    }

    /** 撤销转账：原因必填；条件更新 0 行说明已撤销，幂等返回当前单（两边余额自动回补）。 */
    @Transactional(rollbackFor = Exception.class)
    public CashTransferViews.Row voidTransfer(Long id, CashTransferRequests.Void request) {
        CashTransfer existing = id == null ? null : transferMapper.selectById(id);
        if (existing == null) {
            throw new BizException("转账单不存在，请刷新后重试");
        }
        String reason = trimToNull(request == null ? null : request.reason());
        if (reason == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写撤销原因");
        }
        if (reason.length() > MAX_VOID_REASON) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "撤销原因最多 " + MAX_VOID_REASON + " 字");
        }
        // 撤销会回补两侧余额，与新增等价：搬钱的两端都不能落在已结账区间
        lockGuard.requireOpen(existing.getFromAccountId(), existing.getFromAccountName(),
                existing.getTransferDate());
        lockGuard.requireOpen(existing.getToAccountId(), existing.getToAccountName(),
                existing.getTransferDate());
        transferMapper.voidTransfer(id, reason, LocalDateTime.now());
        return toRow(requireRow(id));
    }

    // ---------- 内部 ----------

    private CashTransferRow requireRow(Long id) {
        CashTransferRow row = id == null ? null : transferMapper.selectRow(id);
        if (row == null) {
            throw new BizException("转账单不存在，请刷新后重试");
        }
        return row;
    }

    /** 账户当前余额（六来源现算）；账户不存在或已逻辑删给 null。 */
    private BigDecimal balanceOf(Long accountId) {
        PaymentAccountRow row = accountId == null ? null : accountMapper.selectRow(accountId);
        return row == null ? null : nz(row.balance());
    }

    /** 单号：{@code ZZ + yyyyMMdd + 6 位}，撞号顺延（最多试 20 次）。 */
    private String nextNo() {
        String prefix = CashTransfer.NO_PREFIX + LocalDate.now().format(DAY);
        for (int seq = 1; seq <= MAX_NO_RETRY; seq++) {
            String no = prefix + String.format("%06d", seq);
            if (transferMapper.countNoOfPrefix(no) == 0) {
                return no;
            }
        }
        throw new BizException("转账单号生成失败，请稍后重试");
    }

    private PaymentAccount requireAccount(Long accountId, String label) {
        PaymentAccount account = accountId == null ? null : accountMapper.selectById(accountId);
        if (account == null) {
            throw new BizException(label + "不存在，请刷新后重试");
        }
        if (account.getStatus() == null || account.getStatus() != PaymentAccount.STATUS_ENABLED) {
            throw new BizException(label + "「" + account.getName() + "」已停用，请换一个账户");
        }
        return account;
    }

    private static BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写转账金额");
        }
        if (amount.stripTrailingZeros().scale() > PurchaseAmounts.MONEY_SCALE) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "转账金额最多两位小数");
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "转账金额必须大于 0");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "转账金额不能大于 99999999.99");
        }
        return amount.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static LocalDate requireDate(LocalDate transferDate) {
        if (transferDate == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择转账日期");
        }
        if (transferDate.isAfter(LocalDate.now())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "转账日期不能晚于今天");
        }
        return transferDate;
    }

    private static String limitText(String text, int max, String label) {
        String value = trimToNull(text);
        if (value != null && value.length() > max) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), label + "最多 " + max + " 字");
        }
        return value;
    }

    private static String normalizeKeyword(String keyword) {
        String text = trimToNull(keyword);
        if (text == null) {
            return null;
        }
        if (text.length() > MAX_KEYWORD) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "关键词最多 " + MAX_KEYWORD + " 字");
        }
        return text;
    }

    private static Integer normalizeStatus(String status) {
        String text = trimToNull(status);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return value == CashTransfer.ACTIVE || value == CashTransfer.VOIDED ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static LocalDate parseDate(String text, LocalDate fallback) {
        String value = trimToNull(text);
        if (value == null) {
            return fallback;
        }
        try {
            return LocalDate.parse(value);
        } catch (RuntimeException ex) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "日期格式不正确");
        }
    }

    private static void assertRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "结束日期不能早于开始日期");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "转账区间不能超过 " + MAX_RANGE_DAYS + " 天");
        }
    }

    private static CashTransferViews.Row toRow(CashTransferRow row) {
        int status = row.status() == null ? CashTransfer.ACTIVE : row.status();
        return new CashTransferViews.Row(row.id(), row.transferNo(), row.fromAccountId(), row.fromAccountName(),
                row.toAccountId(), row.toAccountName(), nz(row.amount()), row.transferDate(), row.handler(),
                status, CashTransferViews.statusLabelOf(status), row.voidReason(), row.voidedAt(), row.remark());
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
