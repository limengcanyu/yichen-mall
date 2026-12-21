package com.yichen.mall.dashboard.service;

import com.yichen.mall.comment.mapper.CommentMapper;
import com.yichen.mall.dashboard.dto.DashboardOverview;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.mapper.FavoriteMapper;
import com.yichen.mall.product.mapper.FootprintMapper;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理端运营看板（M26）：区间 KPI、环比、按天趋势、待办、热销与低库存。
 *
 * <p>放在 {@code yichen-mall-server} 而不是交易模块：指标要读会员与收藏足迹，
 * 而模块依赖是 {@code member → trade → product}，交易模块反向依赖会员会成环。
 *
 * <p>口径见 {@code docs/设计_M26-运营看板.md} §3：区间左闭右开 {@code [start, endExclusive)}，
 * GMV 含后续退款的订单、净 GMV 单独扣减，环比上期为 0 时返回 {@code null}。
 */
@Service
public class DashboardService {

    /** 默认区间天数。 */
    static final int DEFAULT_DAYS = 7;
    /** 允许的区间档位，其它值一律回落默认。 */
    private static final Set<Integer> ALLOWED_DAYS = Set.of(1, 7, 30);
    /** 热销榜条数。 */
    static final int HOT_LIMIT = 5;
    /** 低库存榜条数。 */
    static final int LOW_STOCK_LIMIT = 10;
    private static final int STATUS_UNPAID = 0;
    private static final int STATUS_PAID = 1;
    private static final int STATUS_SHIPPED = 2;
    private static final int STATUS_COMPLETED = 3;
    private static final int STATUS_CANCELED = 4;
    private static final int STATUS_REFUNDING = 5;
    private static final int STATUS_REFUNDED = 6;
    private static final int REFUND_PENDING = 0;
    private static final int REFUND_WAIT_RESHIP = 6;
    private static final int REFUND_WAIT_DIFF_PAY = 8;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int SCALE_AMOUNT = 2;
    private static final int SCALE_RATE = 1;

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final RefundMapper refundMapper;
    private final MemberMapper memberMapper;
    private final FavoriteMapper favoriteMapper;
    private final FootprintMapper footprintMapper;
    private final SkuMapper skuMapper;
    private final CommentMapper commentMapper;
    private final int lowStockThreshold;

    public DashboardService(OrderMapper orderMapper,
                            OrderItemMapper orderItemMapper,
                            RefundMapper refundMapper,
                            MemberMapper memberMapper,
                            FavoriteMapper favoriteMapper,
                            FootprintMapper footprintMapper,
                            SkuMapper skuMapper,
                            CommentMapper commentMapper,
                            @Value("${yichen.mall.dashboard.low-stock-threshold:10}") int lowStockThreshold) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.refundMapper = refundMapper;
        this.memberMapper = memberMapper;
        this.favoriteMapper = favoriteMapper;
        this.footprintMapper = footprintMapper;
        this.skuMapper = skuMapper;
        this.commentMapper = commentMapper;
        this.lowStockThreshold = lowStockThreshold;
    }

    /**
     * 看板概览。
     *
     * @param days 区间天数，只接受 1/7/30，null 或其它值回落 {@value #DEFAULT_DAYS}
     */
    public DashboardOverview overview(Integer days) {
        int rangeDays = normalizeDays(days);
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(rangeDays - 1L);
        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = today.plusDays(1).atStartOfDay();
        LocalDateTime prevStart = start.minusDays(rangeDays);
        LocalDateTime prevEnd = start;

        DashboardOverview.Metrics current = metricsOf(start, end);
        DashboardOverview.Metrics previous = metricsOf(prevStart, prevEnd);
        DashboardOverview.Metrics withCompare = attachCompare(current, previous);

        Map<Integer, Long> byStatus = statusCounts();
        long orderTotal = byStatus.values().stream().mapToLong(Long::longValue).sum();
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        statusCounts.put(String.valueOf(STATUS_UNPAID), byStatus.getOrDefault(STATUS_UNPAID, 0L));
        statusCounts.put(String.valueOf(STATUS_PAID), byStatus.getOrDefault(STATUS_PAID, 0L));
        statusCounts.put(String.valueOf(STATUS_SHIPPED), byStatus.getOrDefault(STATUS_SHIPPED, 0L));
        statusCounts.put(String.valueOf(STATUS_COMPLETED), byStatus.getOrDefault(STATUS_COMPLETED, 0L));
        statusCounts.put(String.valueOf(STATUS_CANCELED), byStatus.getOrDefault(STATUS_CANCELED, 0L));
        statusCounts.put(String.valueOf(STATUS_REFUNDING), byStatus.getOrDefault(STATUS_REFUNDING, 0L));
        statusCounts.put(String.valueOf(STATUS_REFUNDED), byStatus.getOrDefault(STATUS_REFUNDED, 0L));

        BigDecimal salesAmount = orderMapper.sumPaidAmount();

        return new DashboardOverview(
                new DashboardOverview.Range(rangeDays, label(rangeDays),
                        startDate.toString(), today.toString()),
                withCompare,
                previous,
                trend(start, rangeDays, startDate),
                hotProducts(start, end),
                lowStock(),
                new DashboardOverview.Todos(
                        byStatus.getOrDefault(STATUS_PAID, 0L),
                        refundMapper.countByStatus(REFUND_PENDING),
                        refundMapper.countByStatus(REFUND_WAIT_RESHIP),
                        refundMapper.countByStatus(REFUND_WAIT_DIFF_PAY),
                        commentMapper.countPendingReply(),
                        lowStockEnabled() ? skuMapper.countLowStock(lowStockThreshold) : 0L),
                orderTotal,
                statusCounts,
                money(salesAmount));
    }

    /** 区间天数归一：只认 1/7/30。 */
    static int normalizeDays(Integer days) {
        return days != null && ALLOWED_DAYS.contains(days) ? days : DEFAULT_DAYS;
    }

    static String label(int days) {
        return switch (days) {
            case 1 -> "今天";
            case 30 -> "近 30 天";
            default -> "近 7 天";
        };
    }

    /**
     * 环比百分数：上期为 0（或空）时返回 null，避免除零与「+∞」。
     */
    static BigDecimal pctChange(BigDecimal current, BigDecimal prev) {
        if (prev == null || prev.signum() == 0) {
            return null;
        }
        return current.subtract(prev).multiply(HUNDRED).divide(prev, SCALE_RATE, RoundingMode.HALF_UP);
    }

    private DashboardOverview.Metrics metricsOf(LocalDateTime start, LocalDateTime end) {
        BigDecimal gmv = money(orderMapper.sumPayAmountBetween(start, end));
        BigDecimal refundAmount = money(refundMapper.sumRefundedBetween(start, end));
        long orders = orderMapper.countCreatedBetween(start, end);
        long paidOrders = orderMapper.countPaidBetween(start, end);
        BigDecimal netGmv = gmv.subtract(refundAmount).max(BigDecimal.ZERO).setScale(SCALE_AMOUNT,
                RoundingMode.HALF_UP);
        BigDecimal aov = paidOrders == 0 ? BigDecimal.ZERO.setScale(SCALE_AMOUNT, RoundingMode.HALF_UP)
                : gmv.divide(BigDecimal.valueOf(paidOrders), SCALE_AMOUNT, RoundingMode.HALF_UP);
        BigDecimal payRate = rate(paidOrders, orders);
        BigDecimal refundRate = gmv.signum() == 0 ? BigDecimal.ZERO.setScale(SCALE_RATE, RoundingMode.HALF_UP)
                : refundAmount.multiply(HUNDRED).divide(gmv, SCALE_RATE, RoundingMode.HALF_UP);

        return new DashboardOverview.Metrics(
                gmv,
                netGmv,
                orders,
                paidOrders,
                aov,
                payRate,
                refundAmount,
                refundRate,
                memberMapper.countCreatedBetween(start, end),
                favoriteMapper.countCreatedBetween(start, end),
                footprintMapper.countDistinctUsersBetween(start, end),
                null);
    }

    private static DashboardOverview.Metrics attachCompare(DashboardOverview.Metrics current,
                                                           DashboardOverview.Metrics prev) {
        DashboardOverview.Compare compare = new DashboardOverview.Compare(
                pctChange(current.gmv(), prev.gmv()),
                pctChange(current.netGmv(), prev.netGmv()),
                pctChange(BigDecimal.valueOf(current.paidOrders()), BigDecimal.valueOf(prev.paidOrders())),
                pctChange(current.aov(), prev.aov()));
        return new DashboardOverview.Metrics(current.gmv(), current.netGmv(), current.orders(),
                current.paidOrders(), current.aov(), current.payRate(), current.refundAmount(),
                current.refundRate(), current.newMembers(), current.favorites(), current.viewUsers(), compare);
    }

    private List<DashboardOverview.TrendPoint> trend(LocalDateTime start, int days, LocalDate startDate) {
        Map<LocalDate, long[]> ordersByDay = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> gmvByDay = new LinkedHashMap<>();
        LocalDateTime end = start.plusDays(days);
        for (Map<String, Object> row : orderMapper.countDailyPaidBetween(start, end)) {
            LocalDate day = toLocalDate(row.get("day_key"));
            if (day == null) {
                continue;
            }
            ordersByDay.computeIfAbsent(day, key -> new long[1])[0] += toLong(row.get("order_count"));
            gmvByDay.merge(day, money(row.get("pay_sum")), BigDecimal::add);
        }

        List<DashboardOverview.TrendPoint> points = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            LocalDate day = startDate.plusDays(i);
            long[] orders = ordersByDay.get(day);
            points.add(new DashboardOverview.TrendPoint(day.toString(),
                    orders == null ? 0L : orders[0],
                    money(gmvByDay.get(day))));
        }
        return points;
    }

    private List<DashboardOverview.HotProduct> hotProducts(LocalDateTime start, LocalDateTime end) {
        List<DashboardOverview.HotProduct> items = new ArrayList<>(HOT_LIMIT);
        for (Map<String, Object> row : orderItemMapper.selectHotProducts(start, end, HOT_LIMIT)) {
            items.add(new DashboardOverview.HotProduct(
                    toLong(row.get("spu_id")),
                    text(row.get("spu_name")),
                    toLong(row.get("qty")),
                    money(row.get("amount"))));
        }
        return items;
    }

    private List<DashboardOverview.LowStockSku> lowStock() {
        if (!lowStockEnabled()) {
            return List.of();
        }
        List<DashboardOverview.LowStockSku> items = new ArrayList<>(LOW_STOCK_LIMIT);
        for (Map<String, Object> row : skuMapper.selectLowStock(lowStockThreshold, LOW_STOCK_LIMIT)) {
            int stock = (int) toLong(row.get("stock"));
            int locked = (int) toLong(row.get("locked_stock"));
            items.add(new DashboardOverview.LowStockSku(
                    toLong(row.get("id")),
                    text(row.get("sku_name")),
                    text(row.get("spu_name")),
                    stock - locked,
                    locked));
        }
        return items;
    }

    private boolean lowStockEnabled() {
        return lowStockThreshold >= 0;
    }

    private Map<Integer, Long> statusCounts() {
        Map<Integer, Long> byStatus = new LinkedHashMap<>();
        for (Map<String, Object> row : orderMapper.countGroupByStatus()) {
            byStatus.merge((int) toLong(row.get("status_val")), toLong(row.get("order_count")), Long::sum);
        }
        return byStatus;
    }

    private static BigDecimal rate(long numerator, long denominator) {
        if (denominator == 0) {
            return BigDecimal.ZERO.setScale(SCALE_RATE, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(numerator).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(denominator), SCALE_RATE, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(Object value) {
        BigDecimal amount = value instanceof BigDecimal decimal ? decimal
                : value == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(value));
        return amount.setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
    }

    private static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        if (value instanceof Date date) {
            return date.toLocalDate();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate();
        }
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        return text.length() >= 10 ? LocalDate.parse(text.substring(0, 10)) : null;
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return value == null ? 0L : Long.parseLong(String.valueOf(value));
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
