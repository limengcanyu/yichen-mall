package com.yichen.mall.replenish.service;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.replenish.dto.PrepaymentRequests;
import com.yichen.mall.replenish.dto.PrepaymentViews;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.entity.Prepayment;
import com.yichen.mall.replenish.entity.PrepaymentApply;
import com.yichen.mall.replenish.entity.PrepaymentRefund;
import com.yichen.mall.replenish.mapper.PayableQueryMapper;
import com.yichen.mall.replenish.mapper.PrepaymentApplyMapper;
import com.yichen.mall.replenish.mapper.PrepaymentApplyRow;
import com.yichen.mall.replenish.mapper.PrepaymentMapper;
import com.yichen.mall.replenish.mapper.PrepaymentQueryMapper;
import com.yichen.mall.replenish.mapper.PrepaymentRefundMapper;
import com.yichen.mall.replenish.mapper.PrepaymentRefundRow;
import com.yichen.mall.replenish.mapper.PrepaymentRow;
import com.yichen.mall.replenish.mapper.PrepaymentSummaryRow;
import com.yichen.mall.replenish.mapper.PrepaymentTotalsRow;
import com.yichen.mall.replenish.mapper.SupplierBriefRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 供应商预付与付款冲抵、预付款退回（M84 / M85）。
 *
 * <p>六条不变量（改这里之前先读 {@code docs/设计_M84-供应商预付与付款冲抵.md}
 * 与 {@code docs/设计_M85-预付款退回.md}）：
 *
 * <ol>
 *   <li><b>资金流只发生一次</b>：登记预付时钱出账（账户余额第七来源），付款冲抵时<b>不再动账户余额</b>，
 *       付款的现金支出是 {@code amount − prepaidAmount}；退回是<b>资金流入</b>（账户余额第八来源）；</li>
 *   <li><b>余额现算不落列</b>：{@code balance = refundable = amount − used − refunded}，
 *       只在 usedAmount / refundedAmount 上做条件 UPDATE；</li>
 *   <li><b>两个额度各自条件 UPDATE 守</b>：{@link PrepaymentMapper#applyUsed}（上限 {@code amount − refunded}）
 *       与 {@link PrepaymentMapper#addRefunded}（上限 {@code amount − used}）返回 0 就报错，不重试、不重算；</li>
 *   <li><b>作废只接受完全未动过</b>：{@code used = refunded = 0} 才允许；两者任一大于 0 一律拒绝；</li>
 *   <li><b>撤销只置状态、不删行</b>：撤销付款归还 used、撤销退回归还 refunded，明细与退回记录都保留；</li>
 *   <li><b>状态与余额必须自洽</b>：全退到 {@code 4 已退回}，冲抵到 {@code 2 已用完}，都要靠
 *       条件 UPDATE 抢（{@code markRefunded} / {@code markUsedUp}），不能靠「顺手 updateById」。</li>
 * </ol>
 */
@Service
public class PrepaymentService {

    private static final DateTimeFormatter BASIC_ISO_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    /** 单张预付上限，与 DECIMAL(14,2) 的 8 位整数位一致（同 M61 成本价口径）。 */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999.99");

    private static final int MAX_REMARK = 200;
    private static final int MAX_VOID_REASON = 100;
    private static final int MAX_KEYWORD = 32;
    private static final long MAX_PAGE_SIZE = 100;
    private static final long DEFAULT_PAGE_SIZE = 20;
    private static final long MAX_OPTIONS = 50;
    private static final long MAX_EXPORT_ROWS = 20000;

    private final PrepaymentMapper prepaymentMapper;
    private final PrepaymentApplyMapper applyMapper;
    private final PrepaymentRefundMapper refundMapper;
    private final PrepaymentQueryMapper queryMapper;
    private final PayableQueryMapper payableMapper;
    private final PaymentAccountService accountService;
    private final AccountLockGuard lockGuard;

    public PrepaymentService(PrepaymentMapper prepaymentMapper, PrepaymentApplyMapper applyMapper,
                             PrepaymentRefundMapper refundMapper, PrepaymentQueryMapper queryMapper,
                             PayableQueryMapper payableMapper, PaymentAccountService accountService,
                             AccountLockGuard lockGuard) {
        this.prepaymentMapper = prepaymentMapper;
        this.applyMapper = applyMapper;
        this.refundMapper = refundMapper;
        this.queryMapper = queryMapper;
        this.payableMapper = payableMapper;
        this.accountService = accountService;
        this.lockGuard = lockGuard;
    }

    /** 列表：分页 + 全店五数（五数不受筛选影响，页面上「我用筛选看到 3 张、全店余额 5000」并不矛盾）。 */
    public PrepaymentViews.ListView list(Long supplierId, Integer status, String from, String to,
                                         String keyword, long pageNo, long pageSize) {
        long pn = Math.max(1, pageNo);
        long ps = pageSize < 1 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        LocalDate fromDate = parseDate(from);
        LocalDate toDate = exclusiveEnd(to);
        String kw = normalizeKeyword(keyword);
        long total = queryMapper.countList(supplierId, status, fromDate, toDate, kw);
        List<PrepaymentViews.View> records = total == 0 ? List.of()
                : queryMapper.selectList(supplierId, status, fromDate, toDate, kw, (pn - 1) * ps, ps)
                        .stream().map(PrepaymentService::toView).toList();
        return new PrepaymentViews.ListView(PageResult.of(total, records), totals());
    }

    /** 供应商级汇总：行由 SQL 分组，合计对行累加（保证「合计 = 行求和」，不写第二条 SQL）。 */
    public PrepaymentViews.Summary summary() {
        List<PrepaymentSummaryRow> rows = queryMapper.selectSummary();
        List<PrepaymentViews.SupplierTotal> suppliers = new ArrayList<>(rows.size());
        BigDecimal totalAmount = zero();
        BigDecimal used = zero();
        BigDecimal refunded = zero();
        BigDecimal balance = zero();
        long count = 0;
        for (PrepaymentSummaryRow row : rows) {
            totalAmount = totalAmount.add(scale(row.totalAmount()));
            used = used.add(scale(row.usedAmount()));
            refunded = refunded.add(scale(row.refundedAmount()));
            balance = balance.add(scale(row.balance()));
            count += row.activeCount() == null ? 0 : row.activeCount();
            suppliers.add(new PrepaymentViews.SupplierTotal(row.supplierId(), row.supplierName(),
                    scale(row.totalAmount()), scale(row.usedAmount()), scale(row.refundedAmount()),
                    scale(row.balance()), row.activeCount() == null ? 0 : row.activeCount(),
                    row.lastPayDate()));
        }
        PrepaymentViews.Totals all = new PrepaymentViews.Totals(totalAmount, used, refunded, balance,
                count, monthAmount());
        return new PrepaymentViews.Summary(suppliers, all);
    }

    /** 付款抽屉的预付选项：只出「还有余额」的，老的排在前面（先付先抵）。 */
    public List<PrepaymentViews.View> options(Long supplierId) {
        if (supplierId == null) {
            throw new BizException("请先选择供应商");
        }
        return queryMapper.selectOptions(supplierId, MAX_OPTIONS).stream()
                .map(PrepaymentService::toView).toList();
    }

    /** 详情：单头 + 冲抵明细（含被撤销的付款）+ 退回记录（含已撤销的退回）。 */
    public PrepaymentViews.Detail detail(Long id) {
        PrepaymentRow row = requireRow(id);
        List<PrepaymentViews.Apply> applies = queryMapper.selectApplies(id).stream()
                .map(PrepaymentService::toApply).toList();
        return new PrepaymentViews.Detail(toView(row), applies, refunds(id));
    }

    /** 退回记录：撤销的也列出来（靠 {@code statusLabel} / {@code voidReason} 区分）。 */
    public List<PrepaymentViews.Refund> refunds(Long prepaymentId) {
        requireRow(prepaymentId);
        return queryMapper.selectRefunds(prepaymentId).stream()
                .map(PrepaymentService::toRefund).toList();
    }

    /** 登记预付：钱在这一刻出账，落账户名称快照、业务日期不得晚于今天、不得落在已结账期。 */
    @Transactional(rollbackFor = Exception.class)
    public PrepaymentViews.View create(PrepaymentRequests.Create request, String operator) {
        SupplierBriefRow supplier = payableMapper.selectSupplierBrief(request.supplierId());
        if (supplier == null) {
            throw new BizException("供应商不存在，请刷新后重试");
        }
        LocalDate today = LocalDate.now();
        if (request.payDate().isAfter(today)) {
            throw new BizException("付款日期不能晚于今天");
        }
        BigDecimal amount = scale(request.amount());
        if (amount.signum() <= 0) {
            throw new BizException("预付金额必须大于 0");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new BizException("预付金额不能超过 " + MAX_AMOUNT.toPlainString());
        }
        PaymentAccount account = request.accountId() == null ? null
                : accountService.requireEnabled(request.accountId());
        if (account != null) {
            lockGuard.requireOpen(account.getId(), account.getName(), request.payDate());
        }
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }

        Prepayment entity = new Prepayment();
        entity.setPrepayNo(nextPrepayNo());
        entity.setSupplierId(supplier.id());
        entity.setSupplierName(supplier.name());
        entity.setAmount(amount);
        entity.setUsedAmount(zero());
        entity.setRefundedAmount(zero());
        entity.setPayDate(request.payDate());
        entity.setAccountId(account == null ? null : account.getId());
        entity.setAccountName(account == null ? null : account.getName());
        entity.setMethod(request.method());
        entity.setStatus(Prepayment.ACTIVE);
        entity.setRemark(remark);
        entity.setCreatedBy(operator);
        entity.setTenantId(TenantContext.getTenantId());
        prepaymentMapper.insert(entity);
        return toView(requireRow(entity.getId()));
    }

    /** 作废：仅从未被冲抵过；已作废幂等返回当前单。账户余额随之回升（第七来源只算 1/2）。 */
    @Transactional(rollbackFor = Exception.class)
    public PrepaymentViews.View voidOne(Long id, PrepaymentRequests.Void request) {
        PrepaymentRow row = requireRow(id);
        if (row.status() != null && row.status() == Prepayment.VOIDED) {
            return toView(row);
        }
        if (scale(row.usedAmount()).signum() > 0) {
            throw new BizException("这张预付单已经冲抵过付款，不能作废（请先撤销相关付款）");
        }
        if (scale(row.refundedAmount()).signum() > 0) {
            throw new BizException("这张预付单已经登记过退回，不能作废（请先撤销退回）");
        }
        String reason = trimToNull(request.reason());
        if (reason == null) {
            throw new BizException("请填写作废原因");
        }
        if (reason.length() > MAX_VOID_REASON) {
            throw new BizException("作废原因最多 " + MAX_VOID_REASON + " 字");
        }
        int changed = prepaymentMapper.voidOne(id, LocalDateTime.now(), reason);
        if (changed == 0) {
            PrepaymentRow now = queryMapper.selectOne(id);
            if (now != null && now.status() != null && now.status() == Prepayment.VOIDED) {
                return toView(now);
            }
            throw new BizException("作废失败，请刷新后重试");
        }
        return toView(requireRow(id));
    }

    /**
     * 登记退回（M85）：供应商把还没冲抵掉的预付退回来，钱在这一刻<b>入账</b>（账户余额第八来源）。
     *
     * <p>额度在 {@link PrepaymentMapper#addRefunded} 的条件 UPDATE 里守：先读一次可退余额给出可读文案，
     * 真正的闸门是那条 UPDATE——0 行就是并发被抢（或单子刚被作废），统一报「退回失败，请刷新后重试」。
     * 退回后若 {@code used + refunded} 追平总额，由 {@code markRefunded} 翻 {@code 4 已退回}。
     */
    @Transactional(rollbackFor = Exception.class)
    public PrepaymentViews.Refund refund(Long prepaymentId, PrepaymentRequests.Refund request,
                                        String operator) {
        PrepaymentRow row = requireRow(prepaymentId);
        LocalDate today = LocalDate.now();
        if (row.status() != null && row.status() == Prepayment.VOIDED) {
            throw new BizException("这张预付单已作废，不能退回");
        }
        BigDecimal delta = scale(request.amount());
        if (delta.signum() <= 0) {
            throw new BizException("退回金额必须大于 0");
        }
        if (delta.compareTo(MAX_AMOUNT) > 0) {
            throw new BizException("退回金额不能超过 " + MAX_AMOUNT.toPlainString());
        }
        if (request.refundDate().isAfter(today)) {
            throw new BizException("退回日期不能晚于今天");
        }
        if (row.payDate() != null && request.refundDate().isBefore(row.payDate())) {
            throw new BizException("退回日期不能早于预付日期 " + row.payDate());
        }
        BigDecimal refundable = row.refundable();
        if (refundable.signum() <= 0) {
            throw new BizException("这张预付单已全部冲抵，没有可退余额");
        }
        if (delta.compareTo(refundable) > 0) {
            throw new BizException("退回金额超过可退余额：「" + row.prepayNo() + "」可退 "
                    + money(refundable) + "，本次退回 " + money(delta));
        }
        PaymentAccount account = request.accountId() == null ? null
                : accountService.requireEnabled(request.accountId());
        if (account != null) {
            lockGuard.requireOpen(account.getId(), account.getName(), request.refundDate());
        }
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > MAX_REMARK) {
            throw new BizException("备注最多 " + MAX_REMARK + " 字");
        }

        int changed = prepaymentMapper.addRefunded(prepaymentId, delta);
        if (changed == 0) {
            throw new BizException("退回失败，请刷新后重试");
        }

        PrepaymentRefund entity = new PrepaymentRefund();
        entity.setRefundNo(nextRefundNo());
        entity.setPrepaymentId(prepaymentId);
        entity.setPrepayNo(row.prepayNo());
        entity.setSupplierId(row.supplierId());
        entity.setSupplierName(row.supplierName());
        entity.setAmount(delta);
        entity.setRefundDate(request.refundDate());
        entity.setAccountId(account == null ? null : account.getId());
        entity.setAccountName(account == null ? null : account.getName());
        entity.setMethod(request.method());
        entity.setStatus(PrepaymentRefund.ACTIVE);
        entity.setRemark(remark);
        entity.setCreatedBy(operator);
        entity.setTenantId(TenantContext.getTenantId());
        refundMapper.insert(entity);

        prepaymentMapper.markRefunded(prepaymentId);
        return toRefund(requireRefundRow(entity.getId()));
    }

    /**
     * 撤销退回：退回单置 {@code 1 已撤销}、额度回到预付单（{@code refunded_amount} 减回去），
     * {@code 4 已退回 → 1 有效}。已撤销的幂等返回当前单，不报错。
     */
    @Transactional(rollbackFor = Exception.class)
    public PrepaymentViews.Refund voidRefund(Long refundId, PrepaymentRequests.RefundVoid request) {
        PrepaymentRefundRow row = requireRefundRow(refundId);
        if (row.status() != null && row.status() == PrepaymentRefund.VOIDED) {
            return toRefund(row);
        }
        String reason = trimToNull(request.reason());
        if (reason == null) {
            throw new BizException("请填写撤销原因");
        }
        if (reason.length() > MAX_VOID_REASON) {
            throw new BizException("撤销原因最多 " + MAX_VOID_REASON + " 字");
        }
        int changed = refundMapper.voidOne(refundId, LocalDateTime.now(), reason);
        if (changed == 0) {
            PrepaymentRefundRow now = queryMapper.selectRefund(refundId);
            if (now != null && now.status() != null && now.status() == PrepaymentRefund.VOIDED) {
                return toRefund(now);
            }
            throw new BizException("撤销失败，请刷新后重试");
        }
        prepaymentMapper.releaseRefunded(row.prepaymentId(), scale(row.amount()));
        prepaymentMapper.reopenRefunded(row.prepaymentId());
        return toRefund(requireRefundRow(refundId));
    }

    /**
     * 付款登记用：校验这张预付单能不能抵这次付款，返回单头（调用方要拿 supplierId 与余额报文案）。
     *
     * <p>只做<b>读校验</b>，真正扣额度在 {@link #applyToPayment} 的条件 UPDATE 里；
     * 两次之间存在并发窗口，但第 3 步 0 行会兜住。
     */
    public PrepaymentRow requireUsable(Long prepaymentId, Long supplierId, BigDecimal amount) {
        PrepaymentRow row = requireRow(prepaymentId);
        if (row.supplierId() == null || !row.supplierId().equals(supplierId)) {
            throw new BizException("预付单「" + row.prepayNo() + "」不属于所选供应商");
        }
        if (row.status() == null || row.status() == Prepayment.VOIDED) {
            throw new BizException("预付单「" + row.prepayNo() + "」已作废，不能用于冲抵");
        }
        BigDecimal balance = row.balance();
        if (scale(amount).compareTo(balance) > 0) {
            throw new BizException("冲抵金额超过预付余额：「" + row.prepayNo() + "」可用 "
                    + money(balance) + "，本次冲抵 " + money(scale(amount)));
        }
        return row;
    }

    /**
     * 占用预付余额并写冲抵明细（在付款登记的同事务里调用）。
     *
     * <p>条件 UPDATE 返回 0 行 = 余额刚被别人用掉或单子被作废，统一报「预付余额不足」让人刷新重来。
     */
    public void applyToPayment(Long prepaymentId, Long paymentId, String paymentNo, BigDecimal amount,
                               LocalDateTime appliedAt) {
        BigDecimal delta = scale(amount);
        if (delta.signum() <= 0) {
            return;
        }
        int changed = prepaymentMapper.applyUsed(prepaymentId, delta);
        if (changed == 0) {
            throw new BizException("预付余额不足，请刷新后重试");
        }
        prepaymentMapper.markUsedUp(prepaymentId);
        PrepaymentApply apply = new PrepaymentApply();
        apply.setPrepaymentId(prepaymentId);
        apply.setPaymentId(paymentId);
        apply.setPaymentNo(paymentNo);
        apply.setAmount(delta);
        apply.setAppliedAt(appliedAt);
        apply.setTenantId(TenantContext.getTenantId());
        applyMapper.insert(apply);
    }

    /** 撤销付款：把占用的预付余额还回去，{@code 2 已用完 → 1 有效}。明细行保留。 */
    public void releaseFromPayment(Long prepaymentId, BigDecimal amount) {
        BigDecimal delta = scale(amount);
        if (delta.signum() <= 0) {
            return;
        }
        int changed = prepaymentMapper.releaseUsed(prepaymentId, delta);
        if (changed == 0) {
            // 归还失败不抛错：付款撤销的主流程更重要，余额异常留给人看（日志可见，页面 reload 即现）
            return;
        }
        prepaymentMapper.reopen(prepaymentId);
    }

    /** 导出 CSV 14 列（带 BOM），与列表同一口径、不分页。 */
    public byte[] export(Long supplierId, Integer status, String from, String to, String keyword) {
        LocalDate fromDate = parseDate(from);
        LocalDate toDate = exclusiveEnd(to);
        String kw = normalizeKeyword(keyword);
        List<PrepaymentRow> rows = queryMapper.selectForExport(supplierId, status, fromDate, toDate, kw,
                MAX_EXPORT_ROWS + 1);
        if (rows.size() > MAX_EXPORT_ROWS) {
            throw new BizException("导出行数超过 " + MAX_EXPORT_ROWS + " 行，请缩小筛选范围");
        }
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("prepayNo,payDate,supplierName,amount,usedAmount,refundedAmount,refundable,balance,"
                + "accountName,methodLabel,statusLabel,remark,applyCount,refundCount\n");
        for (PrepaymentRow row : rows) {
            sb.append(csv(row.prepayNo())).append(',')
                    .append(row.payDate() == null ? "" : row.payDate()).append(',')
                    .append(csv(row.supplierName())).append(',')
                    .append(money(row.amount())).append(',')
                    .append(money(row.usedAmount())).append(',')
                    .append(money(row.refundedAmount())).append(',')
                    .append(money(row.refundable())).append(',')
                    .append(money(row.balance())).append(',')
                    .append(csv(row.accountName())).append(',')
                    .append(csv(methodLabel(row.method()))).append(',')
                    .append(csv(statusLabel(row.status()))).append(',')
                    .append(csv(row.remark())).append(',')
                    .append(row.applyCount() == null ? 0 : row.applyCount()).append(',')
                    .append(row.refundCount() == null ? 0 : row.refundCount()).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 单号：{@code PP+yyyyMMdd+6 位}，日期段是登记当天，撞号现查顺延。 */
    private String nextPrepayNo() {
        String prefix = "PP" + LocalDate.now().format(BASIC_ISO_DATE);
        int seq = prepaymentMapper.maxSeqOfPrefix(prefix) + 1;
        return prefix + String.format("%06d", seq);
    }

    /** 退回单号：{@code PR+yyyyMMdd+6 位}，日期段是登记当天（退回日期允许回填过去，不参与单号）。 */
    private String nextRefundNo() {
        String prefix = "PR" + LocalDate.now().format(BASIC_ISO_DATE);
        int seq = refundMapper.maxSeqOfPrefix(prefix) + 1;
        return prefix + String.format("%06d", seq);
    }

    private PrepaymentRefundRow requireRefundRow(Long id) {
        PrepaymentRefundRow row = id == null ? null : queryMapper.selectRefund(id);
        if (row == null) {
            throw new BizException("退回单不存在或已删除");
        }
        return row;
    }

    private PrepaymentRow requireRow(Long id) {
        PrepaymentRow row = id == null ? null : queryMapper.selectOne(id);
        if (row == null) {
            throw new BizException("预付单不存在或已删除");
        }
        return row;
    }

    private PrepaymentViews.Totals totals() {
        PrepaymentTotalsRow row = queryMapper.selectTotals();
        BigDecimal totalAmount = row == null ? zero() : scale(row.totalAmount());
        BigDecimal used = row == null ? zero() : scale(row.usedAmount());
        BigDecimal refunded = row == null ? zero() : scale(row.refundedAmount());
        BigDecimal balance = row == null ? zero() : scale(row.balance());
        long count = row == null || row.activeCount() == null ? 0 : row.activeCount();
        return new PrepaymentViews.Totals(totalAmount, used, refunded, balance, count, monthAmount());
    }

    private BigDecimal monthAmount() {
        LocalDate first = LocalDate.now().withDayOfMonth(1);
        return scale(queryMapper.selectAmountBetween(first, first.plusMonths(1)));
    }

    private static PrepaymentViews.View toView(PrepaymentRow row) {
        return new PrepaymentViews.View(row.id(), row.prepayNo(), row.supplierId(), row.supplierName(),
                scale(row.amount()), scale(row.usedAmount()), scale(row.refundedAmount()), row.balance(),
                row.refundable(), row.payDate(), row.accountId(), row.accountName(), row.method(),
                methodLabel(row.method()), row.status(), statusLabel(row.status()), row.voidedAt(),
                row.voidReason(), row.remark(), row.createdBy(), row.createdAt(),
                row.applyCount() == null ? 0L : row.applyCount(),
                row.refundCount() == null ? 0L : row.refundCount());
    }

    private static PrepaymentViews.Refund toRefund(PrepaymentRefundRow row) {
        return new PrepaymentViews.Refund(row.id(), row.refundNo(), row.prepaymentId(), row.prepayNo(),
                row.supplierId(), row.supplierName(), scale(row.amount()), row.refundDate(),
                row.accountId(), row.accountName(), row.method(), methodLabel(row.method()),
                row.status(), refundStatusLabel(row.status()), row.voidedAt(), row.voidReason(),
                row.remark(), row.createdBy(), row.createdAt());
    }

    private static PrepaymentViews.Apply toApply(PrepaymentApplyRow row) {
        boolean voided = row.paymentStatus() != null && row.paymentStatus() == 1;
        return new PrepaymentViews.Apply(row.id(), row.paymentId(), row.paymentNo(), scale(row.amount()),
                row.appliedAt(), row.paymentStatus(), voided, row.paymentVoidedAt());
    }

    static String methodLabel(Integer method) {
        int m = method == null ? 1 : method;
        return switch (m) {
            case 1 -> "银行转账";
            case 2 -> "现金";
            case 3 -> "其它";
            default -> "其它";
        };
    }

    static String statusLabel(Integer status) {
        int s = status == null ? Prepayment.ACTIVE : status;
        return switch (s) {
            case Prepayment.ACTIVE -> "有效";
            case Prepayment.USED_UP -> "已用完";
            case Prepayment.VOIDED -> "已作废";
            case Prepayment.REFUNDED -> "已退回";
            default -> "未知";
        };
    }

    static String refundStatusLabel(Integer status) {
        int s = status == null ? PrepaymentRefund.ACTIVE : status;
        return s == PrepaymentRefund.VOIDED ? "已撤销" : "有效";
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String trimmed = keyword.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_KEYWORD) {
            throw new BizException("关键词最多 " + MAX_KEYWORD + " 字");
        }
        return trimmed;
    }

    private static LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (RuntimeException e) {
            throw new BizException("日期格式不正确，应为 yyyy-MM-dd");
        }
    }

    /** 右端点含当天：转成左闭右开的次日。 */
    private static LocalDate exclusiveEnd(String text) {
        LocalDate to = parseDate(text);
        return to == null ? null : to.plusDays(1);
    }

    private static String trimToNull(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        String text = value.replace("\"", "\"\"");
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text + "\"";
        }
        return text;
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? zero() : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
