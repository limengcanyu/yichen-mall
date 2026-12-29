package com.yichen.mall.replenish.service;

import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.entity.BankStatementLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对账单 CSV 解析（M76）：表头缺失、日期/方向/金额边界、流水号重复、千分位、BOM、
 * 期末余额取「日期最晚那行的最后一个非空值」、区间上限。
 */
class BankStatementCsvTest {

    private final BankStatementCsv csv = new BankStatementCsv(new CsvCodec());

    private static final String HEADER =
            "txnDate,direction,amount,balanceAfter,counterparty,summary,bankTxnNo\n";

    @Test
    void parsesValidFileAndTakesLastBalanceOfLatestDay() {
        String text = HEADER
                + "2026-12-05,2,300.00,44200.00,供应商,货款,BK01\n"
                + "2026-12-05,1,500.00,44700.00,买家,回款,BK02\n"
                + "2026-12-06,2,200.00,44500.00,水电,水电费,BK03\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);

        assertTrue(parsed.valid());
        assertEquals(3, parsed.lines().size());
        assertEquals(LocalDate.of(2026, 12, 5), parsed.periodFrom());
        assertEquals(LocalDate.of(2026, 12, 6), parsed.periodTo());
        assertEquals(new BigDecimal("44500.00"), parsed.statementBalance());
        BankStatementLine first = parsed.lines().get(0);
        assertEquals(2, first.getDirection());
        assertEquals(new BigDecimal("300.00"), first.getAmount());
        assertEquals("BK01", first.getBankTxnNo());
    }

    @Test
    void missingHeaderColumnIsRejectedWholesale() {
        BankStatementCsv.Parsed parsed = csv.parse("txnDate,direction,amount\n2026-12-05,2,300.00\n");
        assertFalse(parsed.valid());
        assertTrue(parsed.errors().get(0).contains("表头必须包含"));
        assertTrue(parsed.lines().isEmpty());
    }

    @Test
    void headerOrderAndCaseDoNotMatter() {
        String text = "Amount,TXNDATE,Direction,BalanceAfter,Counterparty,Summary,BankTxnNo\n"
                + "300.00,2026-12-05,2,44200.00,供应商,货款,BK01\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertTrue(parsed.valid());
        assertEquals(new BigDecimal("300.00"), parsed.lines().get(0).getAmount());
    }

    @Test
    void rejectsBadDateAndReportsDataRowNumber() {
        String text = HEADER + "2026-13-01,2,300.00,,供应商,货款,BK01\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertFalse(parsed.valid());
        assertEquals("第 1 行日期格式不正确", parsed.errors().get(0));
    }

    @Test
    void acceptsSlashDateFormat() {
        String text = HEADER + "2026/12/05,2,300.00,,供应商,货款,BK01\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertTrue(parsed.valid());
        assertEquals(LocalDate.of(2026, 12, 5), parsed.lines().get(0).getTxnDate());
    }

    @Test
    void rejectsUnknownDirection() {
        String text = HEADER + "2026-12-05,3,300.00,,供应商,货款,BK01\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertFalse(parsed.valid());
        assertEquals("第 1 行方向只能是 1 收入或 2 支出", parsed.errors().get(0));
    }

    @Test
    void rejectsZeroAndNegativeAmount() {
        BankStatementCsv.Parsed zero = csv.parse(HEADER + "2026-12-05,2,0,,供应商,货款,BK01\n");
        assertEquals("第 1 行金额必须大于 0", zero.errors().get(0));
        BankStatementCsv.Parsed negative = csv.parse(HEADER + "2026-12-05,2,-5.00,,供应商,货款,BK01\n");
        assertEquals("第 1 行金额必须大于 0", negative.errors().get(0));
    }

    @Test
    void rejectsThreeDecimalAmountInsteadOfRounding() {
        BankStatementCsv.Parsed parsed = csv.parse(HEADER + "2026-12-05,2,300.001,,供应商,货款,BK01\n");
        assertFalse(parsed.valid());
        assertEquals("第 1 行金额格式不正确", parsed.errors().get(0));
    }

    @Test
    void acceptsThousandSeparators() {
        BankStatementCsv.Parsed parsed = csv.parse(HEADER + "2026-12-05,1,\"1,234.56\",,买家,回款,BK01\n");
        assertTrue(parsed.valid());
        assertEquals(new BigDecimal("1234.56"), parsed.lines().get(0).getAmount());
    }

    @Test
    void rejectsDuplicateBankTxnNoInSameFile() {
        String text = HEADER
                + "2026-12-05,2,300.00,,供应商,货款,BK01\n"
                + "2026-12-06,2,300.00,,供应商,货款,BK01\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertFalse(parsed.valid());
        assertTrue(parsed.errors().contains("第 2 行银行流水号重复"));
    }

    @Test
    void blankBankTxnNoIsAllowedAndNotDeduped() {
        String text = HEADER
                + "2026-12-05,2,300.00,,供应商,货款,\n"
                + "2026-12-06,2,300.00,,供应商,货款,\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertTrue(parsed.valid());
        assertNull(parsed.lines().get(0).getBankTxnNo());
    }

    @Test
    void skipsBlankRowsAndKeepsBomWorking() {
        String text = CsvCodec.BOM + HEADER
                + "2026-12-05,2,300.00,,供应商,货款,BK01\n"
                + ",,,,,\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertTrue(parsed.valid());
        assertEquals(1, parsed.lines().size());
    }

    @Test
    void emptyTextIsRejected() {
        BankStatementCsv.Parsed parsed = csv.parse("");
        assertFalse(parsed.valid());
        assertEquals("对账单没有有效数据行", parsed.errors().get(0));
    }

    @Test
    void rangeLongerThan366DaysIsRejected() {
        String text = HEADER
                + "2026-01-01,2,300.00,,供应商,货款,BK01\n"
                + "2027-06-01,2,300.00,,供应商,货款,BK02\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertFalse(parsed.valid());
        assertTrue(parsed.errors().contains("对账单区间不能超过 366 天"));
    }

    @Test
    void tooManyLinesIsRejected() {
        StringBuilder text = new StringBuilder(HEADER);
        for (int i = 1; i <= BankMatchRules.MAX_LINES + 1; i++) {
            text.append("2026-12-05,2,300.00,,供应商,货款,BK").append(i).append('\n');
        }
        BankStatementCsv.Parsed parsed = csv.parse(text.toString());
        assertFalse(parsed.valid());
        assertEquals("对账单最多 " + BankMatchRules.MAX_LINES + " 行", parsed.errors().get(0));
    }

    @Test
    void negativeBalanceIsAllowedAndLongTextIsRejected() {
        String text = HEADER + "2026-12-05,2,300.00,-12.50,供应商,货款,BK01\n";
        assertTrue(csv.parse(text).valid());

        String longName = "对".repeat(65);
        BankStatementCsv.Parsed parsed = csv.parse(HEADER + "2026-12-05,2,300.00,," + longName + ",货款,BK01\n");
        assertTrue(parsed.errors().contains("第 1 行对方户名超长（最多 64 字）"));
    }

    @Test
    void balanceUsesLatestDayEvenWhenFileIsNotSorted() {
        String text = HEADER
                + "2026-12-06,2,200.00,44500.00,水电,水电费,BK03\n"
                + "2026-12-05,2,300.00,44200.00,供应商,货款,BK01\n";
        BankStatementCsv.Parsed parsed = csv.parse(text);
        assertTrue(parsed.valid());
        assertEquals(new BigDecimal("44500.00"), parsed.statementBalance());
    }
}
