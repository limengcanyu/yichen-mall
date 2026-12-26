package com.yichen.mall.discount.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.discount.dto.DiscountRows;
import com.yichen.mall.discount.dto.DiscountViews;
import com.yichen.mall.discount.mapper.DiscountQueryMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 价格与让利复盘（M68）：四层让利的金额、占比、趋势、来源排行与叠加分布。
 *
 * <p><b>纯读、零建表零加列零索引、无缓存</b>——所有数字从 {@code oms_order}（四层金额与支付时间）、
 * {@code oms_order_item}（原价快照）、{@code mkt_coupon}（券名现值）现算。加缓存会让「刚配完活动
 * 看不到数字」，同 M63 / M66 / M67 的结论。
 *
 * <p>四条硬口径（改必须连第 44 套 e2e 一起改，那边逐单勾稽兜底）：
 * <ol>
 *   <li><b>有效单 = 净额 &gt; 0</b>（{@code pay_amount − refunded_amount}）：全退单不计让利，
 *       部分退款按原单金额计（退款不区分「退的是货款还是优惠」）。</li>
 *   <li><b>限时折扣只在明细级</b>：{@code total_amount} 已是折后成交额，{@code discountAmount}
 *       含它、但「商品额 − 三层让利 + 运费 = 实付」里不能再减它一次。</li>
 *   <li><b>让利率分母用原价商品额</b>（不是成交商品额），否则让利越猛比率越失真。</li>
 *   <li><b>比较基准是「无让利单」的商品客单价</b>（四层全 0 的单）；没有这类单时
 *       {@code baseAov / liftRate} 为 {@code null}，不写 0。</li>
 * </ol>
 */
@Service
public class DiscountService {

    /** 只认 7 / 30 / 90 天，其它值回落 30（同 M26 / M63 / M66 / M67 的「非法回落不报错」范式）。 */
    static final int DEFAULT_DAYS = 30;

    static final List<Integer> DAYS = List.of(7, 30, 90);

    static final int DEFAULT_LIMIT = 10;

    static final int MAX_LIMIT = 20;

    static final String DEFAULT_TYPE = "promotion";

    static final List<String> TYPES = List.of("promotion", "coupon", "flash", "point");

    static final int MAX_LAYERS = 4;

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("MM-dd");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DiscountQueryMapper queryMapper;

    public DiscountService(DiscountQueryMapper queryMapper) {
        this.queryMapper = queryMapper;
    }

    /** 让利概览：一次取单据聚合 + 明细聚合 + 无让利单基准，全部 KPI 在内存算完。 */
    public DiscountViews.Summary summary(String daysParam) {
        int days = normalizeDays(daysParam);
        Window window = window(days);
        DiscountRows.OrderAgg agg = orEmpty(queryMapper.orderAggBetween(window.start(), window.end()));
        DiscountRows.LineAgg line = orEmpty(queryMapper.lineAggBetween(window.start(), window.end()));
        DiscountRows.BaseAgg base = orEmpty(queryMapper.baseAggBetween(window.start(), window.end()));

        BigDecimal original = amount2(line.originalAmount());
        BigDecimal goods = amount2(agg.goodsAmount());
        BigDecimal flash = amount2(line.flashAmount());
        BigDecimal promotion = amount2(agg.promotionAmount());
        BigDecimal coupon = amount2(agg.couponAmount());
        BigDecimal point = amount2(agg.pointAmount());
        BigDecimal discount = flash.add(promotion).add(coupon).add(point);
        BigDecimal pay = amount2(agg.payAmount());
        BigDecimal netPay = amount2(agg.netPayAmount());

        long orderCount = agg.orderCount();
        long baseOrders = base.orderCount();
        long discountOrders = Math.max(orderCount - baseOrders, 0);
        BigDecimal baseGoods = amount2(base.goodsAmount());
        BigDecimal baseAov = baseOrders == 0 ? null : divide2(baseGoods, baseOrders);
        BigDecimal discountGoods = goods.subtract(baseGoods);
        BigDecimal goodsAov = discountOrders == 0 ? null : divide2(discountGoods, discountOrders);

        return new DiscountViews.Summary(days, label(days), timeText(window.start()), timeText(window.end()),
                orderCount, original, goods, flash, promotion, coupon, point, discount,
                percentOf(discount, original), amount2(agg.freightAmount()), pay, netPay,
                divide2(netPay, orderCount), discountOrders, percentOf(discountOrders, orderCount),
                baseOrders, baseAov, goodsAov, liftRateOf(goodsAov, baseAov));
    }

    /** 按天趋势：SQL 只回有成交的日子，这里按自然日补齐成恒 {@code days} 个点。 */
    public DiscountViews.Trend trend(String daysParam) {
        int days = normalizeDays(daysParam);
        Window window = window(days);
        Map<String, DiscountRows.DayOrder> dayOrders = new HashMap<>();
        for (DiscountRows.DayOrder row : orEmptyList(queryMapper.dailyOrderBetween(window.start(), window.end()))) {
            dayOrders.put(row.day(), row);
        }
        Map<String, DiscountRows.DayLine> dayLines = new HashMap<>();
        for (DiscountRows.DayLine row : orEmptyList(queryMapper.dailyLineBetween(window.start(), window.end()))) {
            dayLines.put(row.day(), row);
        }
        List<DiscountViews.Point> points = new ArrayList<>();
        LocalDate last = window.end().toLocalDate();
        LocalDate first = last.minusDays(days - 1L);
        for (int i = 0; i < days; i++) {
            LocalDate date = first.plusDays(i);
            String key = DAY.format(date);
            DiscountRows.DayOrder order = dayOrders.get(key);
            DiscountRows.DayLine line = dayLines.get(key);
            BigDecimal original = order == null || line == null ? zero2() : amount2(line.originalAmount());
            BigDecimal flash = order == null || line == null ? zero2() : amount2(line.flashAmount());
            BigDecimal discount = flash
                    .add(order == null ? zero2() : amount2(order.promotionAmount()))
                    .add(order == null ? zero2() : amount2(order.couponAmount()))
                    .add(order == null ? zero2() : amount2(order.pointAmount()));
            points.add(new DiscountViews.Point(key, DAY_LABEL.format(date),
                    order == null ? 0 : order.orderCount(), original, discount, percentOf(discount, original)));
        }
        return new DiscountViews.Trend(days, points);
    }

    /** 来源排行：一类一查；积分没有活动维度，固定返回单行汇总。 */
    public DiscountViews.Sources sources(String typeParam, String daysParam, String limitParam) {
        int days = normalizeDays(daysParam);
        String type = normalizeType(typeParam);
        int limit = normalizeLimit(limitParam);
        Window window = window(days);
        DiscountRows.OrderAgg agg = orEmpty(queryMapper.orderAggBetween(window.start(), window.end()));
        DiscountRows.LineAgg line = orEmpty(queryMapper.lineAggBetween(window.start(), window.end()));
        DiscountRows.BaseAgg base = orEmpty(queryMapper.baseAggBetween(window.start(), window.end()));
        BigDecimal baseAov = base.orderCount() == 0 ? null : divide2(amount2(base.goodsAmount()), base.orderCount());

        BigDecimal total;
        List<DiscountViews.Item> items = new ArrayList<>();
        switch (type) {
            case "coupon" -> {
                total = amount2(agg.couponAmount());
                items.addAll(itemsOf(orEmptyList(queryMapper.sourceCoupons(window.start(), window.end(), limit)),
                        "coupon", total, baseAov));
            }
            case "flash" -> {
                total = amount2(line.flashAmount());
                items.addAll(itemsOf(orEmptyList(queryMapper.sourceFlash(window.start(), window.end(), limit)),
                        "flash", total, baseAov));
            }
            case "point" -> {
                total = amount2(agg.pointAmount());
                items.add(pointItem(agg, total, baseAov));
            }
            default -> {
                total = amount2(agg.promotionAmount());
                items.addAll(itemsOf(orEmptyList(queryMapper.sourcePromotions(window.start(), window.end(), limit)),
                        "promotion", total, baseAov));
            }
        }
        return new DiscountViews.Sources(type, limit, total, items);
    }

    /** 叠加分布：固定 5 桶，SQL 没回的空桶补 0（{@code Σ 单数 = 总单数}）。 */
    public DiscountViews.Stacking stacking(String daysParam) {
        int days = normalizeDays(daysParam);
        Window window = window(days);
        Map<Integer, DiscountRows.LayerRow> rows = new LinkedHashMap<>();
        for (DiscountRows.LayerRow row : orEmptyList(queryMapper.layerAggBetween(window.start(), window.end()))) {
            rows.put(row.layers(), row);
        }
        long total = 0;
        for (DiscountRows.LayerRow row : rows.values()) {
            total += row.orderCount();
        }
        List<DiscountViews.Bucket> buckets = new ArrayList<>();
        for (int layers = 0; layers <= MAX_LAYERS; layers++) {
            DiscountRows.LayerRow row = rows.get(layers);
            long count = row == null ? 0 : row.orderCount();
            buckets.add(new DiscountViews.Bucket(layers, layerLabel(layers), count,
                    percentOf(count, total), row == null ? zero2() : amount2(row.amount())));
        }
        return new DiscountViews.Stacking(total, buckets);
    }

    private List<DiscountViews.Item> itemsOf(List<DiscountRows.SourceRow> rows, String type,
                                             BigDecimal total, BigDecimal baseAov) {
        List<DiscountViews.Item> items = new ArrayList<>();
        for (DiscountRows.SourceRow row : rows) {
            BigDecimal goodsAov = row.orderCount() == 0 ? null : divide2(amount2(row.goodsAmount()), row.orderCount());
            items.add(new DiscountViews.Item(row.id(), nameOf(row, type), row.orderCount(),
                    amount2(row.amount()), percentOf(amount2(row.amount()), total), goodsAov,
                    liftRateOf(goodsAov, baseAov)));
        }
        return items;
    }

    /** 积分单行：没有「活动」维度，名称固定，单数取 {@code points_amount > 0} 的单数。 */
    private DiscountViews.Item pointItem(DiscountRows.OrderAgg agg, BigDecimal total, BigDecimal baseAov) {
        BigDecimal goodsAov = agg.pointOrders() == 0 ? null : divide2(amount2(agg.pointGoodsAmount()), agg.pointOrders());
        return new DiscountViews.Item(null, "积分抵扣", agg.pointOrders(), total, percentOf(total, total),
                goodsAov, liftRateOf(goodsAov, baseAov));
    }

    /** 名称兜底：券被删 → 「优惠券#id」；明细没记活动 id → 类型默认名。 */
    static String nameOf(DiscountRows.SourceRow row, String type) {
        if (row.name() != null && !row.name().isBlank()) {
            return row.name();
        }
        if (row.id() != null) {
            return switch (type) {
                case "coupon" -> "优惠券#" + row.id();
                case "flash" -> "限时折扣#" + row.id();
                default -> "满减活动#" + row.id();
            };
        }
        return switch (type) {
            case "coupon" -> "优惠券";
            case "flash" -> "限时折扣";
            default -> "满减活动";
        };
    }

    /** 提升率唯一实现：差值任一端算不出（基准单不存在 / 分母为 0）就返回 null，不写 0。 */
    private static BigDecimal liftRateOf(BigDecimal goodsAov, BigDecimal baseAov) {
        if (goodsAov == null || baseAov == null) {
            return null;
        }
        return percentOf(goodsAov.subtract(baseAov), baseAov);
    }

    private Window window(int days) {
        LocalDateTime end = LocalDateTime.now();
        return new Window(days, end.minusDays(days), end);
    }

    static int normalizeDays(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_DAYS;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return DAYS.contains(parsed) ? parsed : DEFAULT_DAYS;
        } catch (NumberFormatException e) {
            return DEFAULT_DAYS;
        }
    }

    static String normalizeType(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_TYPE;
        }
        String trimmed = value.trim();
        return TYPES.contains(trimmed) ? trimmed : DEFAULT_TYPE;
    }

    /** 非数字回落 10；是数字但越界（&lt;1 或 &gt;20）报业务错误，不静默截断。 */
    static int normalizeLimit(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_LIMIT;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return DEFAULT_LIMIT;
        }
        if (parsed < 1 || parsed > MAX_LIMIT) {
            throw new BizException("排行条数只能是 1~" + MAX_LIMIT + " 条");
        }
        return parsed;
    }

    static String label(int days) {
        return "近 " + days + " 天";
    }

    static String layerLabel(int layers) {
        return layers == 0 ? "无让利" : layers + " 层";
    }

    static BigDecimal amount2(BigDecimal value) {
        return value == null ? zero2() : value.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal zero2() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal divide2(BigDecimal value, long count) {
        if (count <= 0) {
            return null;
        }
        return amount2(value).divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    static BigDecimal percentOf(long part, long total) {
        if (total <= 0) {
            return null;
        }
        return BigDecimal.valueOf(part).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    static BigDecimal percentOf(BigDecimal part, BigDecimal total) {
        if (part == null || total == null || total.signum() == 0) {
            return null;
        }
        return part.multiply(HUNDRED).divide(total, 2, RoundingMode.HALF_UP);
    }

    private static String timeText(LocalDateTime value) {
        return value == null ? null : MINUTE.format(value);
    }

    private static DiscountRows.OrderAgg orEmpty(DiscountRows.OrderAgg row) {
        return row == null ? DiscountRows.OrderAgg.empty() : row;
    }

    private static DiscountRows.LineAgg orEmpty(DiscountRows.LineAgg row) {
        return row == null ? DiscountRows.LineAgg.empty() : row;
    }

    private static DiscountRows.BaseAgg orEmpty(DiscountRows.BaseAgg row) {
        return row == null ? DiscountRows.BaseAgg.empty() : row;
    }

    private static <T> List<T> orEmptyList(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    private record Window(int days, LocalDateTime start, LocalDateTime end) {
    }
}
