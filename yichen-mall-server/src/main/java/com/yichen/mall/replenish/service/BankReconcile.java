package com.yichen.mall.replenish.service;

import com.yichen.mall.replenish.dto.BankStatementViews;

import java.math.BigDecimal;

/**
 * 银行存款余额调节表（M76）：<b>唯一算式</b>，纯函数。
 *
 * <p>四个数与两条恒等式：
 * <pre>
 *   银有账无净额 bankOnlyNet = 未勾银行行（收入 − 支出）
 *   账有银无净额 bookOnlyNet = 未勾账内流水（流入 − 流出）
 *   调整后银行 = 银行期末 − bankOnlyNet      // 银行多记的收入要减掉、多扣的支出要加回
 *   调整后账面 = 账面期末 − bookOnlyNet      // 账内已记但银行还没做的，也要抵掉
 *   variance  = 调整后银行 − 调整后账面      // 0 才算平；非 0 是真差错
 * </pre>
 *
 * <p><b>两个「减」是同一个道理</b>：净额代表「只有一边记了」的影响，要拿掉之后两边才可比。
 * 早稿写成「一减一加」是符号错，落地时改正（见设计稿 §11）。
 *
 * <p>银行期末余额为 null 时不出差额（{@code variance = null}、{@code balanced = false}）——
 * 没有银行的数就没法说平不平，这时也不允许定稿。
 */
public final class BankReconcile {

    private BankReconcile() {
    }

    /** 出调节表：所有入参都可能为 null（空批次），一律按 0 参与，只有银行期末保留 null 语义。 */
    public static BankStatementViews.Reconcile of(BigDecimal statementBalance, BigDecimal bookBalance,
                                                  BigDecimal bankOnlyNet, BigDecimal bookOnlyNet) {
        BigDecimal bankNet = nz(bankOnlyNet);
        BigDecimal bookNet = nz(bookOnlyNet);
        BigDecimal book = nz(bookBalance);
        BigDecimal adjustedBook = book.subtract(bookNet);
        BigDecimal adjustedBank = statementBalance == null ? null : statementBalance.subtract(bankNet);
        BigDecimal variance = adjustedBank == null ? null : adjustedBank.subtract(adjustedBook);
        boolean balanced = variance != null && variance.signum() == 0;
        return new BankStatementViews.Reconcile(statementBalance, book, bankNet, bookNet,
                adjustedBank, adjustedBook, variance, balanced);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
