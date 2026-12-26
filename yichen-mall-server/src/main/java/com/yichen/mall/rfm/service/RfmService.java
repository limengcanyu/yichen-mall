package com.yichen.mall.rfm.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.rfm.dto.MemberRfmRows;
import com.yichen.mall.rfm.dto.MemberRfmViews;
import com.yichen.mall.rfm.mapper.MemberRfmQueryMapper;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.service.MemberLevelService;
import com.yichen.mall.trade.service.PointService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 会员 RFM 分层（M67）：窗口分群汇总 / 群内会员清单 / 单会员画像。
 *
 * <p><b>纯读、零建表零加列零索引、无缓存</b>——所有数字从 {@code oms_order}（净额与支付时间）与
 * {@code ums_member}（主档）现算，分群结果不落库。加缓存会让「刚下单的会员不进群」，同
 * M63 / M64 / M65 / M66 的结论。
 *
 * <p>三条硬口径（改必须连 e2e 一起改，第 43 套交叉断言兜底）：
 * <ol>
 *   <li><b>有效订单 = 净额 &gt; 0</b>（{@code pay_amount − refunded_amount}）：全退款单既不算一次
 *       购买也不贡献金额，部分退款按净额计入。不用状态白名单——状态枚举会扩展，业务语义不会。</li>
 *   <li><b>R 用自然日差</b>（今天买过 = 0、昨天买过 = 1），不用精确小时差，否则「昨晚 23 点买」
 *       上午显示 0 天、晚上显示 1 天。</li>
 *   <li><b>阈值取中位数</b>且判定含等号；小样本退化（{@code fThreshold = 1} 时全员 F 高）刻意接受，
 *       真实阈值必须下发到页面，否则同一个群名在不同店含义完全不同。</li>
 * </ol>
 */
@Service
public class RfmService {

    /** 只认 30 / 90 / 180 天，其它值回落 90（同 M26 / M66 的「非法回落不报错」范式）。 */
    static final int DEFAULT_DAYS = 90;

    static final List<Integer> DAYS = List.of(30, 90, 180);

    static final int DEFAULT_LIMIT = 20;

    static final int MAX_LIMIT = 50;

    static final int DEFAULT_MONTHS = 12;

    static final List<Integer> MONTHS = List.of(3, 6, 12);

    static final int RECENT_ORDERS = 10;

    /** 本期未消费：与 8 个 RFM 群互斥，不参与中位数计算。 */
    static final String LAPSED = "LAPSED";

    /** 分群码 → 名称；顺序即 {@code summary.segments} 的输出顺序。 */
    static final Map<String, String> SEGMENT_NAMES = segmentNames();

    /** 分群码 → 建议动作；文案唯一实现，前端只展示不拼接。 */
    static final Map<String, String> SEGMENT_ACTIONS = segmentActions();

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final MemberRfmQueryMapper queryMapper;
    private final MemberLevelService memberLevelService;
    private final PointService pointService;

    public RfmService(MemberRfmQueryMapper queryMapper, MemberLevelService memberLevelService,
                      PointService pointService) {
        this.queryMapper = queryMapper;
        this.memberLevelService = memberLevelService;
        this.pointService = pointService;
    }

    /** 分群汇总：{@code Σ segments[].memberCount = memberTotal}、{@code Σ netAmount = amountTotal}。 */
    public MemberRfmViews.Summary summary(String daysParam) {
        Snapshot snapshot = snapshot(normalizeDays(daysParam));
        long activeCount = snapshot.active().size();
        long lapsedCount = snapshot.lapsed().size();
        long memberTotal = activeCount + lapsedCount;
        Map<String, Long> countBySegment = new HashMap<>();
        Map<String, BigDecimal> amountBySegment = new HashMap<>();
        BigDecimal amountTotal = zero2();
        Map<Long, String> segmentOfMember = snapshot.segmentOfMember();
        for (MemberRfmViews.MemberRowView row : snapshot.active()) {
            String segment = segmentOfMember.get(row.memberId());
            countBySegment.merge(segment, 1L, Long::sum);
            amountBySegment.merge(segment, row.netAmount(), BigDecimal::add);
            amountTotal = amountTotal.add(row.netAmount());
        }
        List<MemberRfmViews.SegmentRow> segments = new ArrayList<>();
        for (Map.Entry<String, String> entry : SEGMENT_NAMES.entrySet()) {
            String code = entry.getKey();
            long count = LAPSED.equals(code) ? lapsedCount : countBySegment.getOrDefault(code, 0L);
            BigDecimal amount = LAPSED.equals(code) ? zero2()
                    : amountBySegment.getOrDefault(code, zero2());
            BigDecimal avg = count == 0 ? zero2()
                    : amount.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
            segments.add(new MemberRfmViews.SegmentRow(code, entry.getValue(), count,
                    percentOf(count, memberTotal), amount, percentOf(amount, amountTotal), avg,
                    SEGMENT_ACTIONS.get(code)));
        }
        BigDecimal avgAmount = activeCount == 0 ? null
                : amountTotal.divide(BigDecimal.valueOf(activeCount), 2, RoundingMode.HALF_UP);
        return new MemberRfmViews.Summary(snapshot.days(), label(snapshot.days()),
                snapshot.start().format(MINUTE), snapshot.end().format(MINUTE),
                memberTotal, activeCount, lapsedCount, amountTotal, avgAmount,
                snapshot.thresholds(), segments);
    }

    /**
     * 群内会员清单：8 群按「净额降序 → R 升序 → 会员 ID 升序」，{@code LAPSED} 按「注册时间降序 →
     * 会员 ID 降序」（新注册未买的优先触达）。
     */
    public MemberRfmViews.MemberListView members(String segmentParam, String daysParam,
                                                 String limitParam) {
        Snapshot snapshot = snapshot(normalizeDays(daysParam));
        String segment = normalizeSegment(segmentParam);
        int limit = normalizeLimit(limitParam);
        List<MemberRfmViews.MemberRowView> matched = new ArrayList<>();
        if (LAPSED.equals(segment)) {
            matched.addAll(snapshot.lapsed());
        } else {
            Map<Long, String> segmentOfMember = snapshot.segmentOfMember();
            for (MemberRfmViews.MemberRowView row : snapshot.active()) {
                if (segment.equals(segmentOfMember.get(row.memberId()))) {
                    matched.add(row);
                }
            }
        }
        long memberCount = matched.size();
        if (matched.size() > limit) {
            matched = new ArrayList<>(matched.subList(0, limit));
        }
        return new MemberRfmViews.MemberListView(segment, SEGMENT_NAMES.get(segment),
                snapshot.days(), limit, memberCount, matched);
    }

    /**
     * 单会员画像：三值与分群用与汇总同一个窗口算；月点集用「近 N 个自然月」（与窗口不同源，是趋势，
     * 不是同一口径的另一种说法），点集恒为 {@code months} 个。
     */
    public MemberRfmViews.Profile profile(String memberIdParam, String daysParam, String monthsParam) {
        Long memberId = parseLong(memberIdParam);
        MemberRfmRows.MemberRow member = memberId == null ? null : queryMapper.memberOf(memberId);
        if (member == null) {
            throw new BizException("会员不存在");
        }
        int days = normalizeDays(daysParam);
        int months = normalizeMonths(monthsParam);
        Snapshot snapshot = snapshot(days);
        MemberRfmViews.MemberRowView row = snapshot.byMember().get(member.id());
        if (row == null) {
            // 会员存在但不在快照里（快照与单查之间被删）：按「本期未消费」兜底，不报错
            row = new MemberRfmViews.MemberRowView(member.id(), member.phone(), member.nickname(),
                    member.status(), levelNameOf(member.growth()), null, 0L, zero2(), null,
                    timeTextOf(member.createdAt()));
        }
        String segment = snapshot.segmentOfMember().getOrDefault(member.id(), LAPSED);
        Map<String, Object> pointsView = pointService.view(member.id());
        long growth = numberOrZero(pointsView.get("growth"));
        long points = numberOrZero(pointsView.get("points"));
        List<MemberRfmViews.MonthPoint> monthPoints = monthPoints(member.id(), months);
        List<MemberRfmViews.RecentOrder> recentOrders = new ArrayList<>();
        for (MemberRfmRows.OrderRow order : queryMapper.recentOrders(member.id(), RECENT_ORDERS)) {
            recentOrders.add(new MemberRfmViews.RecentOrder(order.orderNo(),
                    order.payTime() == null ? null : order.payTime().format(MINUTE),
                    amount2(order.payAmount()), amount2(order.refundedAmount()),
                    order.status(), statusLabelOf(order.status())));
        }
        return new MemberRfmViews.Profile(member.id(), member.phone(), member.nickname(),
                member.status(), levelNameOf(member.growth()), growth, points,
                segment, SEGMENT_NAMES.get(segment), row.rDays(), row.orders(), row.netAmount(),
                snapshot.thresholds(), monthPoints, recentOrders);
    }

    /** 一次快照：窗口 + 活跃（含分群）/ 本期未消费 / 阈值，汇总、清单、画像共用（不写第二套查询）。 */
    private Snapshot snapshot(int days) {
        LocalDateTime end = LocalDateTime.now();
        LocalDateTime start = end.minusDays(days);
        LocalDate today = end.toLocalDate();
        List<MemberRfmRows.MemberRow> members = queryMapper.members();
        Map<Long, MemberRfmRows.MemberRow> memberById = new HashMap<>();
        for (MemberRfmRows.MemberRow member : members) {
            memberById.put(member.id(), member);
        }
        List<Base> bases = new ArrayList<>();
        Set<Long> activeIds = new HashSet<>();
        for (MemberRfmRows.MemberOrderAgg agg : queryMapper.orderAggBetween(start, end)) {
            MemberRfmRows.MemberRow member = agg.userId() == null ? null : memberById.get(agg.userId());
            if (member == null) {
                // 游客会话 ID / 已逻辑删除的会员：不进任何会员的统计
                continue;
            }
            BigDecimal net = amount2(agg.netAmount());
            long orders = agg.orderCount() == null ? 0L : agg.orderCount();
            if (orders <= 0 || net.signum() <= 0) {
                continue;
            }
            activeIds.add(member.id());
            bases.add(new Base(member, rDaysOf(agg.lastPayTime(), today), orders, net,
                    agg.lastPayTime()));
        }
        List<Integer> rValues = new ArrayList<>();
        List<Long> fValues = new ArrayList<>();
        List<BigDecimal> mValues = new ArrayList<>();
        for (Base base : bases) {
            rValues.add(base.rDays());
            fValues.add(base.orders());
            mValues.add(base.netAmount());
        }
        Integer rThreshold = medianInt(rValues);
        Long fThreshold = medianLong(fValues);
        BigDecimal mThreshold = medianAmount(mValues);
        MemberRfmViews.Thresholds thresholds = rThreshold == null
                ? new MemberRfmViews.Thresholds(null, null, null)
                : new MemberRfmViews.Thresholds(rThreshold, fThreshold, mThreshold);
        Map<Long, String> segmentOfMember = new HashMap<>();
        List<MemberRfmViews.MemberRowView> active = new ArrayList<>();
        for (Base base : bases) {
            boolean rNear = rThreshold != null && base.rDays() <= rThreshold;
            boolean fHigh = fThreshold == null || base.orders() >= fThreshold;
            boolean mHigh = mThreshold == null || base.netAmount().compareTo(mThreshold) >= 0;
            String segment = segmentOf(rNear, fHigh, mHigh);
            segmentOfMember.put(base.member().id(), segment);
            active.add(viewOf(base));
        }
        active.sort(ACTIVE_ORDER);
        List<MemberRfmViews.MemberRowView> lapsed = new ArrayList<>();
        List<MemberRfmRows.MemberRow> lapsedMembers = new ArrayList<>();
        for (MemberRfmRows.MemberRow member : members) {
            if (!activeIds.contains(member.id())) {
                lapsedMembers.add(member);
            }
        }
        lapsedMembers.sort(LAPSED_ORDER);
        for (MemberRfmRows.MemberRow member : lapsedMembers) {
            lapsed.add(new MemberRfmViews.MemberRowView(member.id(), member.phone(), member.nickname(),
                    member.status(), levelNameOf(member.growth()), null, 0L, zero2(), null,
                    timeTextOf(member.createdAt())));
        }
        Map<Long, MemberRfmViews.MemberRowView> byMember = new HashMap<>();
        for (MemberRfmViews.MemberRowView row : active) {
            byMember.put(row.memberId(), row);
        }
        for (MemberRfmViews.MemberRowView row : lapsed) {
            byMember.put(row.memberId(), row);
        }
        return new Snapshot(days, start, end, active, lapsed, byMember, segmentOfMember, thresholds);
    }

    private List<MemberRfmViews.MonthPoint> monthPoints(Long memberId, int months) {
        LocalDate today = LocalDate.now();
        LocalDate firstOfThisMonth = today.withDayOfMonth(1);
        LocalDate firstMonth = firstOfThisMonth.minusMonths(months - 1L);
        LocalDateTime from = firstMonth.atStartOfDay();
        LocalDateTime to = firstOfThisMonth.plusMonths(1).atStartOfDay();
        Map<String, BigDecimal> byMonth = new HashMap<>();
        for (MemberRfmRows.MonthAmount row : queryMapper.monthAmountBetween(memberId, from, to)) {
            if (row.monthKey() != null) {
                byMonth.merge(row.monthKey(), amount2(row.netAmount()), BigDecimal::add);
            }
        }
        List<MemberRfmViews.MonthPoint> points = new ArrayList<>();
        for (int i = 0; i < months; i++) {
            String month = firstMonth.plusMonths(i).format(MONTH);
            points.add(new MemberRfmViews.MonthPoint(month, monthLabelOf(month),
                    byMonth.getOrDefault(month, zero2())));
        }
        return points;
    }

    private MemberRfmViews.MemberRowView viewOf(Base base) {
        return new MemberRfmViews.MemberRowView(base.member().id(), base.member().phone(),
                base.member().nickname(), base.member().status(), levelNameOf(base.member().growth()),
                base.rDays(), base.orders(), base.netAmount(),
                base.lastPayTime() == null ? null : base.lastPayTime().format(MINUTE),
                timeTextOf(base.member().createdAt()));
    }

    private String levelNameOf(Long growth) {
        var level = memberLevelService.levelOf(growth == null ? 0L : growth);
        return level == null ? "普通会员" : level.getName();
    }

    /**
     * 分群映射唯一实现：F/M 高优先（先分「重要 / 一般」），再看 R 是否近（再分「价值 / 保持、
     * 发展 / 挽留」）。
     */
    static String segmentOf(boolean rNear, boolean fHigh, boolean mHigh) {
        if (fHigh && mHigh) {
            return rNear ? "CHAMPION" : "LOYAL";
        }
        if (mHigh) {
            return rNear ? "POTENTIAL" : "AT_RISK";
        }
        if (fHigh) {
            return rNear ? "VALUE" : "KEEP";
        }
        return rNear ? "DEVELOP" : "HIBERNATE";
    }

    /** R = 自然日差（今天 0、昨天 1），负数收敛为 0（时钟回拨兜底）。 */
    static int rDaysOf(LocalDateTime lastPay, LocalDate today) {
        if (lastPay == null) {
            return 0;
        }
        long days = ChronoUnit.DAYS.between(lastPay.toLocalDate(), today);
        return (int) Math.max(0L, days);
    }

    /** 中位数（整数）：空集返回 null；偶数个取中间两个的算术平均后四舍五入。 */
    static Integer medianInt(List<Integer> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<Integer> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int size = sorted.size();
        if (size % 2 == 1) {
            return sorted.get(size / 2);
        }
        return (int) Math.round((sorted.get(size / 2 - 1) + (double) sorted.get(size / 2)) / 2);
    }

    /** 中位数（长整数），规则同 {@link #medianInt}。 */
    static Long medianLong(List<Long> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int size = sorted.size();
        if (size % 2 == 1) {
            return sorted.get(size / 2);
        }
        return Math.round((sorted.get(size / 2 - 1) + (double) sorted.get(size / 2)) / 2);
    }

    /** 中位数（金额，2 位小数），规则同 {@link #medianInt}。 */
    static BigDecimal medianAmount(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<BigDecimal> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int size = sorted.size();
        if (size % 2 == 1) {
            return sorted.get(size / 2).setScale(2, RoundingMode.HALF_UP);
        }
        return sorted.get(size / 2 - 1).add(sorted.get(size / 2))
                .divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
    }

    static BigDecimal percentOf(long part, long total) {
        if (total <= 0) {
            return zero1();
        }
        return BigDecimal.valueOf(part).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }

    static BigDecimal percentOf(BigDecimal part, BigDecimal total) {
        if (total == null || total.signum() <= 0) {
            return zero1();
        }
        return part.multiply(HUNDRED).divide(total, 1, RoundingMode.HALF_UP);
    }

    static int normalizeDays(String value) {
        Long parsed = parseLong(value);
        if (parsed == null || !DAYS.contains(parsed.intValue())) {
            return DEFAULT_DAYS;
        }
        return parsed.intValue();
    }

    static int normalizeLimit(String value) {
        Long parsed = parseLong(value);
        if (parsed == null || parsed < 1 || parsed > MAX_LIMIT) {
            return DEFAULT_LIMIT;
        }
        return parsed.intValue();
    }

    static int normalizeMonths(String value) {
        Long parsed = parseLong(value);
        if (parsed == null || !MONTHS.contains(parsed.intValue())) {
            return DEFAULT_MONTHS;
        }
        return parsed.intValue();
    }

    /** 分群归一：未知 / 空回落 CHAMPION（不报错，前端下拉不会传脏值）。 */
    static String normalizeSegment(String value) {
        if (value == null || value.isBlank()) {
            return "CHAMPION";
        }
        String upper = value.trim().toUpperCase();
        return SEGMENT_NAMES.containsKey(upper) ? upper : "CHAMPION";
    }

    static String label(int days) {
        return "近 " + days + " 天";
    }

    static BigDecimal amount2(BigDecimal value) {
        return value == null ? zero2() : value.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal zero2() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal zero1() {
        return BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);
    }

    private static String statusLabelOf(Integer status) {
        if (status == null) {
            return null;
        }
        for (OrderStatus value : OrderStatus.values()) {
            if (value.getCode() == status) {
                return value.getLabel();
            }
        }
        return String.valueOf(status);
    }

    private static long numberOrZero(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static String timeTextOf(LocalDateTime value) {
        return value == null ? null : value.format(MINUTE);
    }

    private static String monthLabelOf(String month) {
        int dash = month.indexOf('-');
        String tail = dash < 0 ? month : month.substring(dash + 1);
        return Integer.parseInt(tail) + "月";
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Map<String, String> segmentNames() {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("CHAMPION", "重要价值客户");
        names.put("LOYAL", "重要保持客户");
        names.put("POTENTIAL", "重要发展客户");
        names.put("AT_RISK", "重要挽留客户");
        names.put("VALUE", "一般价值客户");
        names.put("KEEP", "一般保持客户");
        names.put("DEVELOP", "一般发展客户");
        names.put("HIBERNATE", "一般挽留客户");
        names.put(LAPSED, "本期未消费");
        return Collections.unmodifiableMap(names);
    }

    private static Map<String, String> segmentActions() {
        Map<String, String> actions = new LinkedHashMap<>();
        actions.put("CHAMPION", "重点维护：新品首发与专属权益优先给他");
        actions.put("LOYAL", "该回访了：买得多但最近没来，发回归券");
        actions.put("POTENTIAL", "提频：客单价高但只买一次，做搭配推荐");
        actions.put("AT_RISK", "优先挽留：大额客户正在流失，人工跟进");
        actions.put("VALUE", "提客单：来得勤但买得便宜，做加价购");
        actions.put("KEEP", "低成本唤醒：批量发券，不必人工");
        actions.put("DEVELOP", "培养习惯：引导第二次购买");
        actions.put("HIBERNATE", "不投入：自然流失，仅纳入大促群发");
        actions.put(LAPSED, "唤醒：本期一单未下，按注册时间从新到旧触达");
        return Collections.unmodifiableMap(actions);
    }

    /** 8 群清单排序：净额降序 → R 升序 → 会员 ID 升序（排序键可整串复刻，e2e 照此比对）。 */
    private static final Comparator<MemberRfmViews.MemberRowView> ACTIVE_ORDER =
            Comparator.comparing(MemberRfmViews.MemberRowView::netAmount, Comparator.reverseOrder())
                    .thenComparing(MemberRfmViews.MemberRowView::rDays,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(MemberRfmViews.MemberRowView::memberId);

    /** 本期未消费排序：注册时间降序 → 会员 ID 降序（新注册未买的优先触达）。 */
    private static final Comparator<MemberRfmRows.MemberRow> LAPSED_ORDER =
            Comparator.comparing(MemberRfmRows.MemberRow::createdAt,
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(MemberRfmRows.MemberRow::id, Comparator.reverseOrder());

    /** 窗口内的原始指标（分群前）。 */
    private record Base(MemberRfmRows.MemberRow member, int rDays, long orders,
                        BigDecimal netAmount, LocalDateTime lastPayTime) {
    }

    /** 一次快照：汇总 / 清单 / 画像共用，避免同一请求内重复跑窗口聚合。 */
    private record Snapshot(int days, LocalDateTime start, LocalDateTime end,
                            List<MemberRfmViews.MemberRowView> active,
                            List<MemberRfmViews.MemberRowView> lapsed,
                            Map<Long, MemberRfmViews.MemberRowView> byMember,
                            Map<Long, String> segmentOfMember,
                            MemberRfmViews.Thresholds thresholds) {
    }
}
