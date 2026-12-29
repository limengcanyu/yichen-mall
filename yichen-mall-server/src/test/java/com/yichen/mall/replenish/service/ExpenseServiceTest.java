package com.yichen.mall.replenish.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.replenish.dto.ExpenseRequests;
import com.yichen.mall.replenish.dto.ExpenseViews;
import com.yichen.mall.replenish.entity.Expense;
import com.yichen.mall.replenish.entity.PaymentAccount;
import com.yichen.mall.replenish.mapper.ExpenseMapper;
import com.yichen.mall.replenish.mapper.ExpenseRow;
import com.yichen.mall.replenish.mapper.ExpenseTotalsRow;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 费用支出（M73）：科目只认 7 类、金额 > 0 且两位小数不四舍五入、账户必须启用且落名称快照、
 * 日期不得晚于今天、单号撞号顺延、已撤销不可编辑、撤销原因必填且幂等、区间与分页边界。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ExpenseServiceTest {

    private static final long EXPENSE_ID = 11L;
    private static final long ACCOUNT_ID = 7L;

    @Mock
    private ExpenseMapper expenseMapper;

    @Mock
    private PaymentAccountService accountService;

    @Mock
    private AccountLockGuard lockGuard;

    private ExpenseService service;

    /** LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Expense.class);
    }

    @BeforeEach
    void setUp() {
        service = new ExpenseService(expenseMapper, accountService, lockGuard);
        when(accountService.requireEnabled(anyLong())).thenReturn(account());
        when(expenseMapper.selectRow(EXPENSE_ID)).thenReturn(row(Expense.ACTIVE));
        // insert 时回填主键：创建后要按 id 回查详情
        doAnswer(inv -> {
            Expense entity = inv.getArgument(0);
            entity.setId(EXPENSE_ID);
            return 1;
        }).when(expenseMapper).insert(any(Expense.class));
    }

    // ---------- 新建 ----------

    @Test
    void createRejectsUnknownCategory() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(7, "100.00")));
        assertTrue(e.getMessage().contains("费用科目只能是"));
    }

    @Test
    void createRejectsZeroAmount() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(1, "0.00")));
        assertTrue(e.getMessage().contains("支出金额必须大于 0"));
    }

    @Test
    void createRejectsThreeDecimalsWithoutRounding() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(1, "12.345")));
        assertTrue(e.getMessage().contains("支出金额最多两位小数"));
    }

    @Test
    void createRejectsAmountOutOfRange() {
        BizException e = assertThrows(BizException.class, () -> service.create(save(1, "100000000.00")));
        assertTrue(e.getMessage().contains("支出金额不能大于 99999999.99"));
    }

    @Test
    void createRejectsFutureDate() {
        ExpenseRequests.Save request = new ExpenseRequests.Save(1, new BigDecimal("100.00"), ACCOUNT_ID,
                LocalDate.now().plusDays(1), null, null);
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("费用发生日期不能晚于今天"));
    }

    @Test
    void createRejectsEmptyDate() {
        ExpenseRequests.Save request = new ExpenseRequests.Save(1, new BigDecimal("100.00"), ACCOUNT_ID,
                null, null, null);
        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("请选择费用发生日期"));
    }

    @Test
    void createGeneratesDailyNoAndSnapshotsAccountName() {
        when(expenseMapper.countNoOfPrefix(anyString())).thenReturn(0L);
        ArgumentCaptor<Expense> captor = ArgumentCaptor.forClass(Expense.class);

        service.create(save(1, "3000.00"));

        verify(expenseMapper).insert(captor.capture());
        Expense saved = captor.getValue();
        assertTrue(saved.getExpenseNo().startsWith("FX" + LocalDate.now().toString().replace("-", "")));
        assertTrue(saved.getExpenseNo().endsWith("000001"));
        assertEquals("招商银行基本户", saved.getAccountName());
        assertEquals(Expense.ACTIVE, saved.getStatus());
        assertEquals("房租", ExpenseViews.categoryLabelOf(saved.getCategory()));
        assertEquals(0, new BigDecimal("3000.00").compareTo(saved.getAmount()));
    }

    @Test
    void createSkipsDuplicatedNo() {
        // 000001 已占用、000002 空闲 → 落到 000002
        when(expenseMapper.countNoOfPrefix(anyString())).thenReturn(1L, 0L);
        ArgumentCaptor<Expense> captor = ArgumentCaptor.forClass(Expense.class);

        service.create(save(1, "100.00"));

        verify(expenseMapper).insert(captor.capture());
        assertTrue(captor.getValue().getExpenseNo().endsWith("000002"));
    }

    @Test
    void createFailsWhenNoAvailableWithinRetries() {
        when(expenseMapper.countNoOfPrefix(anyString())).thenReturn(1L);
        BizException e = assertThrows(BizException.class, () -> service.create(save(1, "100.00")));
        assertTrue(e.getMessage().contains("费用单号生成失败"));
    }

    @Test
    void createRejectsDisabledAccount() {
        when(accountService.requireEnabled(anyLong()))
                .thenThrow(new BizException("付款账户「现金」已停用，请换一个账户"));
        BizException e = assertThrows(BizException.class, () -> service.create(save(1, "100.00")));
        assertTrue(e.getMessage().contains("已停用"));
    }

    // ---------- 编辑与撤销 ----------

    @Test
    void updateRejectsVoidedExpense() {
        when(expenseMapper.selectById(EXPENSE_ID)).thenReturn(entity(Expense.VOIDED));
        BizException e = assertThrows(BizException.class, () -> service.update(EXPENSE_ID, save(1, "100.00")));
        assertTrue(e.getMessage().contains("已撤销的费用不能编辑"));
    }

    @Test
    void updateRejectsMissingExpense() {
        when(expenseMapper.selectById(99L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.update(99L, save(1, "100.00")));
    }

    @Test
    void updateClearsNullableFieldsThroughSetClause() {
        when(expenseMapper.selectById(EXPENSE_ID)).thenReturn(entity(Expense.ACTIVE));
        // 经办人/备注都传 null：必须走 set() 写入（updateById 会跳过 null 导致清不掉）
        ExpenseRequests.Save request = new ExpenseRequests.Save(2, new BigDecimal("55.50"), ACCOUNT_ID,
                LocalDate.now(), null, null);

        service.update(EXPENSE_ID, request);

        verify(expenseMapper).update(isNull(), any());
    }

    @Test
    void voidRequiresReason() {
        when(expenseMapper.selectById(EXPENSE_ID)).thenReturn(entity(Expense.ACTIVE));
        BizException e = assertThrows(BizException.class,
                () -> service.voidExpense(EXPENSE_ID, new ExpenseRequests.Void("  ")));
        assertTrue(e.getMessage().contains("请填写撤销原因"));
    }

    @Test
    void voidRejectsTooLongReason() {
        when(expenseMapper.selectById(EXPENSE_ID)).thenReturn(entity(Expense.ACTIVE));
        BizException e = assertThrows(BizException.class,
                () -> service.voidExpense(EXPENSE_ID, new ExpenseRequests.Void("x".repeat(101))));
        assertTrue(e.getMessage().contains("撤销原因最多 100 字"));
    }

    @Test
    void voidIsIdempotentWhenAlreadyVoided() {
        when(expenseMapper.selectById(EXPENSE_ID)).thenReturn(entity(Expense.VOIDED));
        when(expenseMapper.selectRow(EXPENSE_ID)).thenReturn(row(Expense.VOIDED));
        when(expenseMapper.voidExpense(eq(EXPENSE_ID), anyString(), any())).thenReturn(0);

        ExpenseViews.Row view = service.voidExpense(EXPENSE_ID, new ExpenseRequests.Void("重复撤销"));

        // 幂等：第二次撤销不改写已记录的原因，仍是首次撤销留下的那条
        assertEquals("已撤销", view.statusLabel());
        assertEquals("金额登记错", view.voidReason());
    }

    @Test
    void voidWritesConditionalUpdate() {
        when(expenseMapper.selectById(EXPENSE_ID)).thenReturn(entity(Expense.ACTIVE));
        when(expenseMapper.voidExpense(eq(EXPENSE_ID), anyString(), any())).thenReturn(1);

        service.voidExpense(EXPENSE_ID, new ExpenseRequests.Void("金额登记错"));

        verify(expenseMapper).voidExpense(eq(EXPENSE_ID), eq("金额登记错"), any(LocalDateTime.class));
    }

    // ---------- 列表与详情 ----------

    @Test
    void listRejectsRangeTooLong() {
        BizException e = assertThrows(BizException.class,
                () -> service.list("2025-01-01", "2026-12-29", null, null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("费用区间不能超过 366 天"));
    }

    @Test
    void listRejectsFromAfterTo() {
        BizException e = assertThrows(BizException.class,
                () -> service.list("2026-12-29", "2026-12-01", null, null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("结束日期不能早于开始日期"));
    }

    @Test
    void listRejectsBadDate() {
        BizException e = assertThrows(BizException.class,
                () -> service.list("2026/12/01", null, null, null, null, null, 1, 20));
        assertTrue(e.getMessage().contains("日期格式不正确"));
    }

    @Test
    void listClampsPageSizeToHundred() {
        when(expenseMapper.selectRows(any(), any(), any(), any(), any(), any(), eq(0L), eq(100L)))
                .thenReturn(List.of());

        ExpenseViews.ListView view = service.list(null, null, null, null, null, null, 1, 500);

        assertEquals(100L, view.pageSize());
    }

    @Test
    void listMapsTotalsAndRows() {
        when(expenseMapper.countRows(any(), any(), any(), any(), any(), any())).thenReturn(1L);
        when(expenseMapper.selectRows(any(), any(), any(), any(), any(), any(), eq(0L), eq(20L)))
                .thenReturn(List.of(row(Expense.ACTIVE)));
        when(expenseMapper.selectTotals(any(), any())).thenReturn(new ExpenseTotalsRow(
                new BigDecimal("3200.00"), 1L, 0L));

        ExpenseViews.ListView view = service.list(null, null, null, null, null, null, 1, 20);

        assertEquals(1L, view.total());
        assertEquals(LocalDate.now(), view.totals().to());
        assertEquals(0, new BigDecimal("3200.00").compareTo(view.totals().expenseTotal()));
        assertEquals(1L, view.totals().expenseCount());
        assertEquals("房租", view.rows().get(0).categoryLabel());
        assertEquals("有效", view.rows().get(0).statusLabel());
    }

    @Test
    void detailRejectsMissingExpense() {
        when(expenseMapper.selectRow(99L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.detail(99L));
    }

    // ---------- 文案 ----------

    @Test
    void categoryLabelsCoverSevenKinds() {
        assertEquals("房租", ExpenseViews.categoryLabelOf(Expense.CATEGORY_RENT));
        assertEquals("水电", ExpenseViews.categoryLabelOf(Expense.CATEGORY_UTILITY));
        assertEquals("工资", ExpenseViews.categoryLabelOf(Expense.CATEGORY_SALARY));
        assertEquals("物流", ExpenseViews.categoryLabelOf(Expense.CATEGORY_LOGISTICS));
        assertEquals("办公", ExpenseViews.categoryLabelOf(Expense.CATEGORY_OFFICE));
        assertEquals("营销", ExpenseViews.categoryLabelOf(Expense.CATEGORY_MARKETING));
        assertEquals("其他", ExpenseViews.categoryLabelOf(Expense.CATEGORY_OTHER));
    }

    // ---------- 造数 ----------

    private static ExpenseRequests.Save save(int category, String amount) {
        return new ExpenseRequests.Save(category, new BigDecimal(amount), ACCOUNT_ID, LocalDate.now(),
                "张三", "月度房租");
    }

    private static PaymentAccount account() {
        PaymentAccount account = new PaymentAccount();
        account.setId(ACCOUNT_ID);
        account.setName("招商银行基本户");
        account.setStatus(PaymentAccount.STATUS_ENABLED);
        return account;
    }

    private static Expense entity(int status) {
        Expense expense = new Expense();
        expense.setId(EXPENSE_ID);
        expense.setExpenseNo("FX20261229000001");
        expense.setCategory(Expense.CATEGORY_RENT);
        expense.setAmount(new BigDecimal("3000.00"));
        expense.setAccountId(ACCOUNT_ID);
        expense.setAccountName("招商银行基本户");
        expense.setExpenseDate(LocalDate.now());
        expense.setStatus(status);
        return expense;
    }

    private static ExpenseRow row(int status) {
        return new ExpenseRow(EXPENSE_ID, "FX20261229000001", Expense.CATEGORY_RENT,
                new BigDecimal("3000.00"), ACCOUNT_ID, "招商银行基本户", LocalDate.now(), "张三",
                status, status == Expense.VOIDED ? "金额登记错" : null,
                status == Expense.VOIDED ? LocalDateTime.now() : null, "月度房租");
    }
}
