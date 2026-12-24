package com.yichen.mall.payment.channel;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 模拟支付渠道对账单（M54）。
 *
 * <p>默认<b>全对</b>：把库内该账期的成功支付单原样映射成渠道流水
 * （{@code channelTradeNo = MOCK + payNo}），这样「没有差异」是默认态，符合多数日子。
 *
 * <p>演示与 e2e 需要差异，由 {@code inject} 显式注入，三个标记各造一类：
 * <ul>
 *   <li>{@code channelOnly} —— 追加一笔库内不存在的流水（渠道有、库里没有）</li>
 *   <li>{@code localOnly} —— 丢掉最后一笔（库里有、渠道没有）</li>
 *   <li>{@code amountMismatch} —— 第一笔金额 +0.01（两边都有但数不同）</li>
 * </ul>
 * 顺序固定为「先改金额 → 再丢弃 → 最后追加」，同一组标记的产出是确定性的，便于断言。
 */
@Component
public class MockReconChannel implements ReconChannel {

    /** 渠道编码。 */
    public static final String CODE = "mock";

    /** 注入：渠道独有。 */
    public static final String INJECT_CHANNEL_ONLY = "channelOnly";

    /** 注入：库内独有。 */
    public static final String INJECT_LOCAL_ONLY = "localOnly";

    /** 注入：金额不符。 */
    public static final String INJECT_AMOUNT_MISMATCH = "amountMismatch";

    /** 注入的差异流水号前缀。 */
    private static final String PHANTOM_PREFIX = "MOCKX";

    /** 金额不符的统一偏移量。 */
    private static final BigDecimal MISMATCH_DELTA = new BigDecimal("0.01");

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public boolean supports(String channel) {
        return CODE.equalsIgnoreCase(channel);
    }

    @Override
    public List<BillLine> billOf(BillQuery query, List<LocalBill> localBills) {
        List<BillLine> lines = new ArrayList<>();
        if (localBills != null) {
            for (LocalBill bill : localBills) {
                lines.add(new BillLine(bill.payNo(), CODE.toUpperCase() + bill.payNo(),
                        bill.amount(), bill.payTime()));
            }
        }
        Set<String> inject = query.inject();
        if (inject.contains(INJECT_AMOUNT_MISMATCH) && !lines.isEmpty()) {
            BillLine first = lines.get(0);
            lines.set(0, new BillLine(first.outTradeNo(), first.channelTradeNo(),
                    first.amount().add(MISMATCH_DELTA), first.paidAt()));
        }
        if (inject.contains(INJECT_LOCAL_ONLY) && !lines.isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        if (inject.contains(INJECT_CHANNEL_ONLY)) {
            // 稳定可重复：同一天同一个渠道永远生成同一个单号，重复对账不会出现不同结果
            String phantomNo = PHANTOM_PREFIX + query.reconDate().format(DAY);
            lines.add(new BillLine(phantomNo, phantomNo + "-TXN", MISMATCH_DELTA,
                    query.reconDate().atTime(23, 59, 58)));
        }
        return lines;
    }

    /** 解析注入标记：空串按无注入；未知标记忽略（不因拼错让接口 500）。 */
    public static Set<String> parseInject(String inject) {
        if (inject == null || inject.isBlank()) {
            return Set.of();
        }
        Set<String> result = new java.util.LinkedHashSet<>();
        for (String part : inject.split(",")) {
            String token = part.trim();
            if (INJECT_CHANNEL_ONLY.equals(token) || INJECT_LOCAL_ONLY.equals(token)
                    || INJECT_AMOUNT_MISMATCH.equals(token)) {
                result.add(token);
            }
        }
        return Set.copyOf(result);
    }

    /** 该账期是否可能产生差异（供前端提示与单测断言）。 */
    public static boolean hasInjection(Set<String> inject) {
        return inject != null && !inject.isEmpty();
    }

    /** 账期日（保留方法名以便排查日志阅读）。 */
    static String dayOf(BillQuery query) {
        LocalDate date = query.reconDate();
        return date == null ? null : date.format(DAY);
    }
}
