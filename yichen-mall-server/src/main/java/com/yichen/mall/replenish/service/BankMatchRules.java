package com.yichen.mall.replenish.service;

import com.yichen.mall.replenish.mapper.AccountFlowRow;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 银行对账的匹配判定（M76）：<b>纯函数，唯一实现</b>。
 *
 * <p>四条硬规则：
 * <ol>
 *   <li><b>金额一分不差</b>：{@code compareTo == 0}，没有容差——容差会让「差 0.01」悄悄过去；</li>
 *   <li><b>方向必须一致</b>：银行收入对账内流入、银行支出对账内流出；</li>
 *   <li><b>日期窗口 3 天</b>：{@code |银行日期 − 流水日期| ≤ 3}，常量不引配置（跨周末的到账延迟是常态，
 *       再长就会把不同月的流水吸进来）；</li>
 *   <li><b>只信唯一候选</b>：候选 0 条或 ≥2 条都不自动勾——同金额同日多笔是常态，
 *       宁可让人看，也不能随机勾错（错勾比不勾更贵）。</li>
 * </ol>
 *
 * <p><b>有效流水判据</b>（{@link #isEffectiveFlow}）必须与 {@code PaymentAccountMapper.selectDailyFlows}
 * 同一批 WHERE：回款恒有效（{@code status=1} 是成功支付），付款 / 费用 / 转账 {@code status=0} 才有效。
 */
public final class BankMatchRules {

    /** 自动勾对的日期窗口（天）：银行入账与本系统记账的时间差。 */
    public static final int WINDOW_DAYS = 3;

    /** 单文件上限 2MB（与 M44/M46 的导入同一口径）。 */
    public static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    /** 单文件最多 2000 行：对账单是一个月的流水，再多说明拿错了文件。 */
    public static final int MAX_LINES = 2000;

    /** 对账单区间上限 366 天。 */
    public static final int MAX_RANGE_DAYS = 366;

    /** 候选列表上限（手工勾对弹层）。 */
    public static final int MAX_CANDIDATES = 20;

    /** 预览最多回 10 行示例。 */
    public static final int PREVIEW_SAMPLE = 10;

    /** 预览最多回 20 条错误，避免一个坏文件刷满响应。 */
    public static final int MAX_ERRORS = 20;

    private BankMatchRules() {
    }

    /** 日期差是否在窗口内（两端含）。 */
    public static boolean inWindow(LocalDate bankDate, LocalDate flowDate) {
        if (bankDate == null || flowDate == null) {
            return false;
        }
        return Math.abs(ChronoUnit.DAYS.between(bankDate, flowDate)) <= WINDOW_DAYS;
    }

    /** 金额是否相等（一分不差）。 */
    public static boolean sameAmount(BigDecimal bankAmount, BigDecimal flowAmount) {
        if (bankAmount == null || flowAmount == null) {
            return false;
        }
        return bankAmount.compareTo(flowAmount) == 0;
    }

    /** 方向是否一致（银行 direction 与流水 direction 同一套编码：1 入 / 2 出）。 */
    public static boolean sameDirection(Integer bankDirection, Integer flowDirection) {
        return bankDirection != null && bankDirection.equals(flowDirection);
    }

    /** 有效流水：回款恒有效；付款 / 费用 / 转账看 status=0（与日记账逐日聚合同一判据）。 */
    public static boolean isEffectiveFlow(Integer source, Integer status) {
        if (source == null) {
            return false;
        }
        if (source == AccountFlowRow.SOURCE_RECEIPT) {
            return true;
        }
        return status != null && status == 0;
    }

    /** 一条银行行能否勾到这条流水：方向 + 金额 + 日期窗口。 */
    public static boolean matchable(LocalDate bankDate, Integer bankDirection, BigDecimal bankAmount,
                                    AccountFlowRow flow) {
        return flow != null
                && isEffectiveFlow(flow.source(), flow.status())
                && sameDirection(bankDirection, flow.direction())
                && sameAmount(bankAmount, flow.amount())
                && inWindow(bankDate, dateOf(flow));
    }

    /** 唯一候选：0 条与多条都返回 null（调用方把它算进 ambiguous / noCandidate）。 */
    public static AccountFlowRow uniqueCandidate(List<AccountFlowRow> candidates) {
        if (candidates == null || candidates.size() != 1) {
            return null;
        }
        return candidates.get(0);
    }

    /** 流水的业务日期（{@code occurredAt} 的日期部分）。 */
    public static LocalDate dateOf(AccountFlowRow flow) {
        return flow == null || flow.occurredAt() == null ? null : flow.occurredAt().toLocalDate();
    }
}
