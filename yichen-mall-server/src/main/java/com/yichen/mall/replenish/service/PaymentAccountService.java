package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.replenish.dto.PayableViews;
import com.yichen.mall.replenish.dto.PaymentAccountRequests;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.entity.Payment;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.AccountFlowRow;
import com.yichen.mall.replenish.mapper.PaymentAccountMapper;
import com.yichen.mall.replenish.mapper.PaymentAccountRow;
import com.yichen.mall.replenish.mapper.PaymentAccountTotalsRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 付款账户与资金流水（M72）。
 *
 * <p>六条硬规则：
 * <ol>
 *   <li><b>余额现算不落列</b>：{@code 期初 − Σ(该账户 status=0 的付款金额)}，撤销自动回加，
 *       不写反向流水、不做负数红冲；</li>
 *   <li><b>编码建后不可改</b>：留空自动 {@code AC+4 位}（先插后回写），手填不得占用该号段；</li>
 *   <li><b>名称同店唯一</b>、银行类型必须填开户行（项目惯例：唯一性现查，不建带 deleted 的唯一键）；</li>
 *   <li><b>停用不影响历史</b>：只是不能再选进新付款单，已挂该账户的付款、余额、流水照常统计；</li>
 *   <li><b>流水含已撤销行</b>，区间 {@code [from, to+1)} 左闭右开；</li>
 *   <li><b>不校验余额不足</b>：付款是已发生的财务事实，负余额由页面提示。</li>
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
    private static final int MAX_SORT_NO = 9999;
    private static final long DEFAULT_PAGE_SIZE = 20;
    /** 单页上限 50（比全局 100 更紧：一行要带聚合余额，别一次拉全表）。 */
    private static final long MAX_PAGE_SIZE = 50;
    private static final int RECENT_FLOWS = 10;
    private static final LocalDate EPOCH = LocalDate.of(1970, 1, 1);

    /** 自动号段：{@code AC + 数字}，手填不得占用（同 M44 的 SP 号段做法）。 */
    private static final Pattern AUTO_SEGMENT = Pattern.compile("^AC\\d+$");
    private static final Pattern MANUAL_CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,31}$");

    private final PaymentAccountMapper accountMapper;

    public PaymentAccountService(PaymentAccountMapper accountMapper) {
        this.accountMapper = accountMapper;
    }

    // ---------- 读 ----------

    /** 账户列表：全店 KPI + 分页账户行（余额与已付在同一 SQL 里聚合）。 */
    public PaymentAccountViews.ListView list(String days, String keyword, String status,
                                             long pageNo, long pageSize) {
        int range = normalizeDays(days);
        String kw = normalizeKeyword(keyword);
        Integer st = normalizeStatus(status);
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        long total = accountMapper.countRows(kw, st);
        long offset = (pn - 1) * ps;
        List<PaymentAccountViews.Row> rows = new ArrayList<>();
        for (PaymentAccountRow row : accountMapper.selectRows(kw, st, offset, ps)) {
            rows.add(toRow(row));
        }
        PaymentAccountTotalsRow totals = accountMapper.selectTotals();
        LocalDate today = LocalDate.now();
        LocalDateTime from = today.minusDays(range - 1L).atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay();
        BigDecimal windowPaid = nz(accountMapper.selectWindowPaid(from, to));
        PaymentAccountViews.Totals kpi = new PaymentAccountViews.Totals(range,
                PaymentAccountViews.daysLabel(range),
                totals == null ? 0 : nzLong(totals.accountCount()),
                totals == null ? 0 : nzLong(totals.enabledCount()),
                totals == null ? BigDecimal.ZERO : nz(totals.balanceTotal()),
                totals == null ? BigDecimal.ZERO : nz(totals.paidTotal()),
                totals == null ? BigDecimal.ZERO : nz(totals.shopPaidTotal()),
                windowPaid);
        return new PaymentAccountViews.ListView(pn, ps, total, kpi, rows);
    }

    /** 账户详情：账户行 + 最近 10 笔流水（含已撤销）。 */
    public PaymentAccountViews.Detail detail(Long id) {
        PaymentAccountRow row = requireRow(id);
        LocalDate from = row.openingDate() == null ? EPOCH : row.openingDate();
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = LocalDate.now().plusDays(1).atStartOfDay();
        List<PaymentAccountViews.Flow> flows = new ArrayList<>();
        for (AccountFlowRow flow : accountMapper.selectFlows(row.id(), start, end, 0, RECENT_FLOWS)) {
            flows.add(toFlow(flow));
        }
        return new PaymentAccountViews.Detail(toRow(row), flows);
    }

    /** 账户流水：付款单粒度、含已撤销，区间 {@code [from, to+1)}。 */
    public PaymentAccountViews.FlowList flows(Long id, String fromText, String toText,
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
        long pn = PageQuery.pageNo(pageNo);
        long ps = Math.min(PageQuery.pageSize(pageSize, DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        long total = accountMapper.countFlows(row.id(), start, end);
        long offset = (pn - 1) * ps;
        List<PaymentAccountViews.Flow> flows = new ArrayList<>();
        for (AccountFlowRow flow : accountMapper.selectFlows(row.id(), start, end, offset, ps)) {
            flows.add(toFlow(flow));
        }
        return new PaymentAccountViews.FlowList(row.id(), from, to, nz(row.balance()), nz(row.paidAmount()),
                pn, ps, total, flows);
    }

    /** 付款登记用：账户必须存在且在启用，返回实体供落快照。 */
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
        return toRow(requireRow(account.getId()));
    }

    /**
     * 编辑账户：编码不可改；可空字段清空必须走 {@code set()}（{@code updateById} 会跳过 null，
     * 清空开户行/账号/期初日期写不进去）。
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
                .set(PaymentAccount::getOpeningBalance, opening)
                .set(PaymentAccount::getOpeningDate, openingDate)
                .set(PaymentAccount::getSortNo, sortNo)
                .set(PaymentAccount::getRemark, remark));
        return toRow(requireRow(id));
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
        return toRow(requireRow(id));
    }

    // ---------- 内部 ----------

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

    private PaymentAccountViews.Row toRow(PaymentAccountRow row) {
        int type = row.type() == null ? PaymentAccount.TYPE_BANK : row.type();
        int status = row.status() == null ? PaymentAccount.STATUS_ENABLED : row.status();
        return new PaymentAccountViews.Row(row.id(), row.code(), row.name(), type,
                PaymentAccountViews.typeLabelOf(type), row.bankName(),
                PaymentAccountViews.maskAccountNo(row.accountNo()), nz(row.openingBalance()),
                row.openingDate(), nz(row.paidAmount()), nz(row.balance()), nzLong(row.paymentCount()),
                status, PaymentAccountViews.statusLabelOf(status), row.sortNo(), row.remark());
    }

    private static PaymentAccountViews.Flow toFlow(AccountFlowRow row) {
        int method = row.method() == null ? Payment.METHOD_TRANSFER : row.method();
        int status = row.status() == null ? Payment.ACTIVE : row.status();
        return new PaymentAccountViews.Flow(row.paymentId(), row.paymentNo(), row.paidAt(), nz(row.amount()),
                row.supplierId(), row.supplierName(), method, PayableViews.methodLabelOf(method),
                status, PaymentAccountViews.flowStatusLabelOf(status), row.voidedAt(), row.voidReason(),
                row.remark(), (int) nzLong(row.itemCount()));
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP)
                : value.setScale(PurchaseAmounts.MONEY_SCALE, RoundingMode.HALF_UP);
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
