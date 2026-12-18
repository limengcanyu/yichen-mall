package com.yichen.mall.trade.service;

import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端概览统计：订单总数、状态分布（含退款中/已退款）、待审退款数、累计交易额与近 7 天趋势。
 *
 * <p>全部走数据库聚合，不再依赖「拉最近 N 单在前端算」，订单量增长后指标仍然准确。
 */
@Service
public class DashboardService {

    /** 趋势展示天数（含今天）。 */
    static final int TREND_DAYS = 7;

    private static final int STATUS_UNPAID = 0;
    private static final int STATUS_PAID = 1;
    private static final int STATUS_SHIPPED = 2;
    private static final int STATUS_COMPLETED = 3;
    private static final int STATUS_CANCELED = 4;
    /** 退款中 */
    private static final int STATUS_REFUNDING = 5;
    /** 已退款 */
    private static final int STATUS_REFUNDED = 6;
    /** 退款单待审核 */
    private static final int REFUND_PENDING = 0;

    private final OrderMapper orderMapper;
    private final RefundMapper refundMapper;

    public DashboardService(OrderMapper orderMapper, RefundMapper refundMapper) {
        this.orderMapper = orderMapper;
        this.refundMapper = refundMapper;
    }

    /** 概览数据，键顺序固定，便于前端直接使用。 */
    public Map<String, Object> overview() {
        Map<Integer, Long> byStatus = new HashMap<>();
        long orderTotal = 0L;
        for (Map<String, Object> row : orderMapper.countGroupByStatus()) {
            int status = (int) toLong(row.get("status_val"));
            long count = toLong(row.get("order_count"));
            byStatus.merge(status, count, Long::sum);
            orderTotal += count;
        }

        Map<String, Object> statusCounts = new LinkedHashMap<>();
        statusCounts.put(String.valueOf(STATUS_UNPAID), byStatus.getOrDefault(STATUS_UNPAID, 0L));
        statusCounts.put(String.valueOf(STATUS_PAID), byStatus.getOrDefault(STATUS_PAID, 0L));
        statusCounts.put(String.valueOf(STATUS_SHIPPED), byStatus.getOrDefault(STATUS_SHIPPED, 0L));
        statusCounts.put(String.valueOf(STATUS_COMPLETED), byStatus.getOrDefault(STATUS_COMPLETED, 0L));
        statusCounts.put(String.valueOf(STATUS_CANCELED), byStatus.getOrDefault(STATUS_CANCELED, 0L));
        statusCounts.put(String.valueOf(STATUS_REFUNDING), byStatus.getOrDefault(STATUS_REFUNDING, 0L));
        statusCounts.put(String.valueOf(STATUS_REFUNDED), byStatus.getOrDefault(STATUS_REFUNDED, 0L));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderTotal", orderTotal);
        result.put("statusCounts", statusCounts);
        result.put("pendingShip", byStatus.getOrDefault(STATUS_PAID, 0L));
        // 待审核退款单独给一个数：它不体现在订单状态上（订单此时是 5 退款中），但需要人工处理
        result.put("pendingRefund", refundMapper.countByStatus(REFUND_PENDING));

        BigDecimal amount = orderMapper.sumPaidAmount();
        result.put("salesAmount", (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP));

        result.put("trend", trend());
        return result;
    }

    private List<Map<String, Object>> trend() {
        LocalDate today = LocalDate.now();
        LocalDate since = today.minusDays(TREND_DAYS - 1L);
        Map<LocalDate, Long> daily = new HashMap<>();
        for (Map<String, Object> row : orderMapper.countDailySince(since.atStartOfDay())) {
            LocalDate day = toLocalDate(row.get("day_key"));
            if (day != null) {
                daily.merge(day, toLong(row.get("day_count")), Long::sum);
            }
        }

        List<Map<String, Object>> trend = new ArrayList<>(TREND_DAYS);
        for (int i = 0; i < TREND_DAYS; i++) {
            LocalDate day = since.plusDays(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("date", day.toString());
            item.put("count", daily.getOrDefault(day, 0L));
            trend.add(item);
        }
        return trend;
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
}
