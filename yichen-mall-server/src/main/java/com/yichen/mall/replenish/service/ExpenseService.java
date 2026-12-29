package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.replenish.dto.ExpenseRequests;
import com.yichen.mall.replenish.dto.ExpenseViews;
import com.yichen.mall.replenish.entity.Expense;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.ExpenseMapper;
import com.yichen.mall.replenish.mapper.ExpenseRow;
import com.yichen.mall.replenish.mapper.ExpenseTotalsRow;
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
import java.util.Set;

/**
 * 费用支出（M73）：资金账户的第三条流出腿。
 *
 * <p>六条硬规则：
 * <ol>
 *   <li><b>只认内置 7 类科目</b>（1 房租 / 2 水电 / 3 工资 / 4 物流 / 5 办公 / 6 营销 / 9 其他），
 *       不做可配置字典（设计 §十 拍板：等真有报表口径差异再升级）；</li>
 *   <li><b>金额必须 > 0、最多两位小数</b>（超两位直接拒绝不四舍五入，同 M61 成本价）；</li>
 *   <li><b>账户必须存在且启用</b>，落 {@code account_name} 快照（改名不回刷）；</li>
 *   <li><b>撤销只置状态</b>：{@code 0 → 1} 条件更新，不删行、不写反向流水，账户余额随过滤自动回加；
 *       重复撤销幂等返回当前单；</li>
 *   <li><b>已撤销的单不能编辑</b>——要改只能重新登记一张（账上留痕）；</li>
 *   <li><b>不写 {@code pms_stock_log}、不动库存</b>：费用与货无关。</li>
 * </ol>
 *
 * <p>单号 {@code FX + yyyyMMdd + 6 位当日序号}，撞号现查顺延（不建带 deleted 的唯一键，同 M62/M71）。
 */
@Service
public class ExpenseService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Set<Integer> CATEGORIES = Set.of(
            Expense.CATEGORY_RENT, Expense.CATEGORY_UTILITY, Expense.CATEGORY_SALARY,
            Expense.CATEGORY_LOGISTICS, Expense.CATEGORY_OFFICE, Expense.CATEGORY_MARKETING,
            Expense.CATEGORY_OTHER);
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

    private final ExpenseMapper expenseMapper;
    private final PaymentAccountService accountService;
    /** 结账锁定（M75）：登记 / 编辑 / 撤销都要过「业务日期是否已结账」这一关。 */
    private final AccountLockGuard lockGuard;

    public ExpenseService(ExpenseMapper expenseMapper, PaymentAccountService accountService,
                          AccountLockGuard lockGuard) {
        this.expenseMapper = expenseMapper;
        this.accountService = accountService;
        this.lockGuard = lockGuard;
    }

    // ---------- 读 ----------

    /** 费用列表：区间 + 关键词（单号/经办人/备注）+ 科目 / 账户 / 状态筛选。 */
    public ExpenseViews.ListView list(String fromText, String toText, String keyword, String category,
                                      Long accountId, String status, long pageNo, long pageSize) {
        LocalDate today = LocalDate.now();
        LocalDate from = parseDate(fromText, today.minusDays(DEFAULT_RANGE_DAYS - 1L));
        LocalDate to = parseDate(toText, today);
        assertRange(from, to);
        String kw = normalizeKeyword(keyword);
        Integer cat = normalizeCategory(category);
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        LocalDate toExclusive = to.plusDays(1);
        long total = expenseMapper.countRows(from, toExclusive, kw, cat, accountId, st);
        long offset = (pn - 1) * ps;
        List<ExpenseViews.Row> rows = new ArrayList<>();
        for (ExpenseRow row : expenseMapper.selectRows(from, toExclusive, kw, cat, accountId, st, offset, ps)) {
            rows.add(toRow(row));
        }
        ExpenseTotalsRow totals = expenseMapper.selectTotals(from, toExclusive);
        ExpenseViews.Totals kpi = new ExpenseViews.Totals(from, to,
                totals == null ? zero() : nz(totals.expenseTotal()),
                totals == null ? 0L : nzLong(totals.expenseCount()),
                totals == null ? 0L : nzLong(totals.voidedCount()));
        return new ExpenseViews.ListView(pn, ps, total, kpi, rows);
    }

    /** 费用详情。 */
    public ExpenseViews.Row detail(Long id) {
        return toRow(requireRow(id));
    }

    // ---------- 写 ----------

    /** 登记费用：校验 → 生成单号 → 插入（账户名称落快照）。 */
    @Transactional(rollbackFor = Exception.class)
    public ExpenseViews.Row create(ExpenseRequests.Save request) {
        int category = requireCategory(request.category());
        BigDecimal amount = normalizeAmount(request.amount());
        PaymentAccount account = accountService.requireEnabled(request.accountId());
        LocalDate expenseDate = requireDate(request.expenseDate());
        lockGuard.requireOpen(account.getId(), account.getName(), expenseDate);
        String handler = limitText(request.handler(), MAX_HANDLER, "经办人");
        String remark = limitText(request.remark(), MAX_REMARK, "备注");

        Expense expense = new Expense();
        expense.setExpenseNo(nextNo());
        expense.setCategory(category);
        expense.setAmount(amount);
        expense.setAccountId(account.getId());
        expense.setAccountName(account.getName());
        expense.setExpenseDate(expenseDate);
        expense.setHandler(handler);
        expense.setStatus(Expense.ACTIVE);
        expense.setRemark(remark);
        expense.setTenantId(TenantContext.getTenantId());
        expenseMapper.insert(expense);
        return toRow(requireRow(expense.getId()));
    }

    /** 编辑费用：只允许改有效单；账户换了要同步换名称快照。 */
    @Transactional(rollbackFor = Exception.class)
    public ExpenseViews.Row update(Long id, ExpenseRequests.Save request) {
        Expense existing = id == null ? null : expenseMapper.selectById(id);
        if (existing == null) {
            throw new BizException("费用单不存在，请刷新后重试");
        }
        if (existing.getStatus() != null && existing.getStatus() == Expense.VOIDED) {
            throw new BizException("已撤销的费用不能编辑，请重新登记一张");
        }
        int category = requireCategory(request.category());
        BigDecimal amount = normalizeAmount(request.amount());
        PaymentAccount account = accountService.requireEnabled(request.accountId());
        LocalDate expenseDate = requireDate(request.expenseDate());
        // 编辑会同时改「金额 / 账户 / 日期」，等于撤销原账再记新账：原位置与新位置都要未结账
        lockGuard.requireOpen(existing.getAccountId(), existing.getAccountName(), existing.getExpenseDate());
        lockGuard.requireOpen(account.getId(), account.getName(), expenseDate);
        String handler = limitText(request.handler(), MAX_HANDLER, "经办人");
        String remark = limitText(request.remark(), MAX_REMARK, "备注");

        // 可空字段（经办人 / 备注）清空必须走 set()：updateById 会跳过 null，清不掉
        expenseMapper.update(null, new LambdaUpdateWrapper<Expense>()
                .eq(Expense::getId, id)
                .set(Expense::getCategory, category)
                .set(Expense::getAmount, amount)
                .set(Expense::getAccountId, account.getId())
                .set(Expense::getAccountName, account.getName())
                .set(Expense::getExpenseDate, expenseDate)
                .set(Expense::getHandler, handler)
                .set(Expense::getRemark, remark));
        return toRow(requireRow(id));
    }

    /** 撤销费用：原因必填；条件更新 0 行说明已撤销，幂等返回当前单。 */
    @Transactional(rollbackFor = Exception.class)
    public ExpenseViews.Row voidExpense(Long id, ExpenseRequests.Void request) {
        Expense existing = id == null ? null : expenseMapper.selectById(id);
        if (existing == null) {
            throw new BizException("费用单不存在，请刷新后重试");
        }
        String reason = trimToNull(request == null ? null : request.reason());
        if (reason == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写撤销原因");
        }
        if (reason.length() > MAX_VOID_REASON) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "撤销原因最多 " + MAX_VOID_REASON + " 字");
        }
        // 撤销会改余额，与新增等价：已结账区间内的一笔账不能往回抹
        lockGuard.requireOpen(existing.getAccountId(), existing.getAccountName(), existing.getExpenseDate());
        expenseMapper.voidExpense(id, reason, LocalDateTime.now());
        return toRow(requireRow(id));
    }

    // ---------- 内部 ----------

    private ExpenseRow requireRow(Long id) {
        ExpenseRow row = id == null ? null : expenseMapper.selectRow(id);
        if (row == null) {
            throw new BizException("费用单不存在，请刷新后重试");
        }
        return row;
    }

    /** 单号：{@code FX + yyyyMMdd + 6 位}，撞号顺延（最多试 20 次）。 */
    private String nextNo() {
        String prefix = Expense.NO_PREFIX + LocalDate.now().format(DAY);
        for (int seq = 1; seq <= MAX_NO_RETRY; seq++) {
            String no = prefix + String.format("%06d", seq);
            if (expenseMapper.countNoOfPrefix(no) == 0) {
                return no;
            }
        }
        throw new BizException("费用单号生成失败，请稍后重试");
    }

    private int requireCategory(Integer category) {
        if (category == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择费用科目");
        }
        if (!CATEGORIES.contains(category)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "费用科目只能是 1 房租 / 2 水电 / 3 工资 / 4 物流 / 5 办公 / 6 营销 / 9 其他");
        }
        return category;
    }

    private static BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写支出金额");
        }
        if (amount.stripTrailingZeros().scale() > PurchaseAmounts.MONEY_SCALE) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "支出金额最多两位小数");
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "支出金额必须大于 0");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "支出金额不能大于 99999999.99");
        }
        return amount.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static LocalDate requireDate(LocalDate expenseDate) {
        if (expenseDate == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择费用发生日期");
        }
        if (expenseDate.isAfter(LocalDate.now())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "费用发生日期不能晚于今天");
        }
        return expenseDate;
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

    private static Integer normalizeCategory(String category) {
        String text = trimToNull(category);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return CATEGORIES.contains(value) ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Integer normalizeStatus(String status) {
        String text = trimToNull(status);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return value == Expense.ACTIVE || value == Expense.VOIDED ? value : null;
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
                    "费用区间不能超过 " + MAX_RANGE_DAYS + " 天");
        }
    }

    private static ExpenseViews.Row toRow(ExpenseRow row) {
        int category = row.category() == null ? Expense.CATEGORY_OTHER : row.category();
        int status = row.status() == null ? Expense.ACTIVE : row.status();
        return new ExpenseViews.Row(row.id(), row.expenseNo(), category,
                ExpenseViews.categoryLabelOf(category), nz(row.amount()), row.accountId(), row.accountName(),
                row.expenseDate(), row.handler(), status, ExpenseViews.statusLabelOf(status),
                row.voidReason(), row.voidedAt(), row.remark());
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
