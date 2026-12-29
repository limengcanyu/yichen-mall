package com.yichen.mall.replenish.service;

import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.replenish.entity.BankStatement;
import com.yichen.mall.replenish.entity.BankStatementLine;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 银行对账单 CSV 解析（M76）：只认运营从网银 / 手机银行导出的那种表格。
 *
 * <p>格式约定（与 M44/M46 的导入一致，复用 {@link CsvCodec}）：
 * 表头必须含 7 列 {@code txnDate,direction,amount,balanceAfter,counterparty,summary,bankTxnNo}
 * （顺序无关、大小写不敏感、多余列忽略）；一行一条流水；全空行跳过；UTF-8 BOM 自动去掉。
 *
 * <p>四条边界，都在这里（而不是 Controller）：
 * <ol>
 *   <li><b>金额恒为正</b>：方向由 {@code direction} 表达，金额带负号是导出错了不是「支出」；</li>
 *   <li><b>金额最多两位小数</b>：不四舍五入，多余位数直接拒（舍入会悄悄改金额，同 M61 成本价）；</li>
 *   <li><b>同文件 {@code bankTxnNo} 不得重复</b>：银行流水号是天然幂等键，重复说明导了两次；</li>
 *   <li><b>银行期末余额取「日期最晚那行的最后一个非空值」</b>：网银导出通常是升序，末行余额即期末；
 *       余额列允许为空（很多导出不带），余额允许为负（透支）。</li>
 * </ol>
 *
 * <p>错误一律带「第 N 行」（数据行口径，不含表头），最多保留 20 条 —— 一个坏文件不该刷满响应。
 */
@Service
public class BankStatementCsv {

    /** 必须存在的 7 列（小写比较）。 */
    public static final List<String> COLUMNS =
            List.of("txndate", "direction", "amount", "balanceafter", "counterparty", "summary", "banktxnno");

    /** 数据库列宽上限（超出直接拒，避免「截断落库」这种静默坏事）。 */
    private static final int MAX_COUNTERPARTY = 64;
    private static final int MAX_SUMMARY = 128;
    private static final int MAX_BANK_NO = 64;

    /** 金额 / 余额格式：纯数字 + 最多两位小数（千分位逗号在解析前去掉）。 */
    private static final Pattern MONEY = Pattern.compile("-?\\d{1,12}(\\.\\d{1,2})?");

    private static final DateTimeFormatter SLASH = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final CsvCodec csvCodec;

    public BankStatementCsv(CsvCodec csvCodec) {
        this.csvCodec = csvCodec;
    }

    /** 解析结果：可导入行 + 区间 + 期末余额 + 错误（有错不许导入）。 */
    public record Parsed(LocalDate periodFrom, LocalDate periodTo, BigDecimal statementBalance,
                         List<BankStatementLine> lines, List<String> errors) {

        public boolean valid() {
            return errors.isEmpty() && !lines.isEmpty();
        }
    }

    /** 解析整份 CSV；任何情况下都不抛异常，错误全部收集到 {@link Parsed#errors()}。 */
    public Parsed parse(String text) {
        List<String> errors = new ArrayList<>();
        List<List<String>> rows = csvCodec.parse(text);
        if (rows.isEmpty()) {
            return failure(errors, "对账单没有有效数据行");
        }
        Map<String, Integer> header = headerOf(rows.get(0));
        for (String column : COLUMNS) {
            if (!header.containsKey(column)) {
                return failure(errors,
                        "对账单表头必须包含 txnDate,direction,amount,balanceAfter,counterparty,summary,bankTxnNo");
            }
        }
        if (rows.size() - 1 > BankMatchRules.MAX_LINES) {
            return failure(errors, "对账单最多 " + BankMatchRules.MAX_LINES + " 行");
        }
        List<BankStatementLine> lines = new ArrayList<>();
        Set<String> seenBankNo = new HashSet<>();
        LocalDate from = null;
        LocalDate to = null;
        BigDecimal balance = null;
        LocalDate balanceDate = null;
        int dataNo = 0;
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (isBlankRow(row)) {
                continue;
            }
            dataNo++;
            String prefix = "第 " + dataNo + " 行";
            String counterpartyText = cell(row, header, "counterparty");
            String summaryText = cell(row, header, "summary");
            String bankNoText = cell(row, header, "banktxnno");
            checkLength(counterpartyText, MAX_COUNTERPARTY, prefix + "对方户名超长（最多 " + MAX_COUNTERPARTY + " 字）",
                    errors);
            checkLength(summaryText, MAX_SUMMARY, prefix + "摘要超长（最多 " + MAX_SUMMARY + " 字）", errors);
            checkLength(bankNoText, MAX_BANK_NO, prefix + "银行流水号超长（最多 " + MAX_BANK_NO + " 字）", errors);
            String bankTxnNo = trimTo(bankNoText);
            if (bankTxnNo != null && !seenBankNo.add(bankTxnNo)) {
                errors.add(prefix + "银行流水号重复");
            }
            LocalDate txnDate = parseDate(cell(row, header, "txndate"), prefix + "日期格式不正确", errors);
            Integer direction = parseDirection(cell(row, header, "direction"),
                    prefix + "方向只能是 1 收入或 2 支出", errors);
            BigDecimal amount = parseAmount(cell(row, header, "amount"), prefix, errors);
            BigDecimal balanceAfter = null;
            String balanceText = cell(row, header, "balanceafter");
            if (!isBlank(balanceText)) {
                balanceAfter = parseBalance(balanceText, prefix + "余额格式不正确", errors);
            }
            if (txnDate == null || direction == null || amount == null) {
                continue;
            }
            BankStatementLine line = new BankStatementLine();
            line.setTxnDate(txnDate);
            line.setDirection(direction);
            line.setAmount(amount);
            line.setBalanceAfter(balanceAfter);
            line.setCounterparty(trimTo(counterpartyText));
            line.setSummary(trimTo(summaryText));
            line.setBankTxnNo(bankTxnNo);
            lines.add(line);
            if (from == null || txnDate.isBefore(from)) {
                from = txnDate;
            }
            if (to == null || txnDate.isAfter(to)) {
                to = txnDate;
            }
            if (balanceAfter != null && (balanceDate == null || !txnDate.isBefore(balanceDate))) {
                balance = balanceAfter;
                balanceDate = txnDate;
            }
        }
        if (lines.isEmpty()) {
            errors.add("对账单没有有效数据行");
        }
        if (from != null && to != null && ChronoUnit.DAYS.between(from, to) + 1 > BankMatchRules.MAX_RANGE_DAYS) {
            errors.add("对账单区间不能超过 " + BankMatchRules.MAX_RANGE_DAYS + " 天");
        }
        if (!errors.isEmpty()) {
            return new Parsed(from, to, balance, lines, capped(errors));
        }
        return new Parsed(from, to, balance, lines, List.of());
    }

    private static Parsed failure(List<String> errors, String message) {
        errors.add(message);
        return new Parsed(null, null, null, List.of(), capped(errors));
    }

    /** 表头名 → 列下标（小写、去空白）。重复表头取第一个。 */
    private static Map<String, Integer> headerOf(List<String> headerRow) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < headerRow.size(); i++) {
            String name = headerRow.get(i) == null ? "" : headerRow.get(i).trim().toLowerCase();
            map.putIfAbsent(name, i);
        }
        return map;
    }

    private static String cell(List<String> row, Map<String, Integer> header, String column) {
        Integer index = header.get(column);
        if (index == null || index >= row.size()) {
            return null;
        }
        return row.get(index);
    }

    private static boolean isBlankRow(List<String> row) {
        for (String cell : row) {
            if (cell != null && !cell.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static void checkLength(String text, int max, String message, List<String> errors) {
        if (text != null && text.trim().length() > max) {
            errors.add(message);
        }
    }

    private static LocalDate parseDate(String text, String message, List<String> errors) {
        if (isBlank(text)) {
            errors.add(message);
            return null;
        }
        String value = text.trim();
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDate.parse(value, SLASH);
            } catch (DateTimeParseException again) {
                errors.add(message);
                return null;
            }
        }
    }

    private static Integer parseDirection(String text, String message, List<String> errors) {
        if (isBlank(text)) {
            errors.add(message);
            return null;
        }
        String value = text.trim();
        if ("1".equals(value)) {
            return BankStatement.DIRECTION_IN;
        }
        if ("2".equals(value)) {
            return BankStatement.DIRECTION_OUT;
        }
        errors.add(message);
        return null;
    }

    /** 金额：必须 > 0、最多两位小数（不四舍五入）。 */
    private static BigDecimal parseAmount(String text, String prefix, List<String> errors) {
        if (isBlank(text)) {
            errors.add(prefix + "金额格式不正确");
            return null;
        }
        String value = strip(text);
        if (!MONEY.matcher(value).matches()) {
            errors.add(prefix + "金额格式不正确");
            return null;
        }
        BigDecimal amount = new BigDecimal(value);
        if (amount.signum() <= 0) {
            errors.add(prefix + "金额必须大于 0");
            return null;
        }
        return amount;
    }

    /** 余额：可空、可为负（透支），最多两位小数。 */
    private static BigDecimal parseBalance(String text, String message, List<String> errors) {
        String value = strip(text);
        if (!MONEY.matcher(value).matches()) {
            errors.add(message);
            return null;
        }
        return new BigDecimal(value);
    }

    /** 去掉空白与千分位逗号（网银导出常见 {@code 1,234.56}）。 */
    private static String strip(String text) {
        return text == null ? "" : text.trim().replace(",", "").replace(" ", "");
    }

    private static String trimTo(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        return value.isEmpty() ? null : value;
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static List<String> capped(List<String> errors) {
        return errors.size() <= BankMatchRules.MAX_ERRORS
                ? List.copyOf(errors)
                : List.copyOf(errors.subList(0, BankMatchRules.MAX_ERRORS));
    }
}
