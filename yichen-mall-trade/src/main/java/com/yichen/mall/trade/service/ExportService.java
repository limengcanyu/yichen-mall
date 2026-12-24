package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.web.CsvDownload;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.dto.SettlementView;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.Settlement;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderItemExportRow;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.SettlementMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 数据导出中心（M52 / M53）：订单流水、订单明细、结算单三张 CSV 报表。
 *
 * <p>三条口径：
 * <ul>
 *   <li><b>只查单表</b>：一行一单 / 一行一结算单（明细报表由 {@code OrderItemMapper} 一条 join 取），
 *       复用不了 {@code adminPage}——分页被
 *       {@code PageQuery.MAX_PAGE_SIZE = 100} 收口，取不到全量；也不为导出另写一套带装饰的列表。</li>
 *   <li><b>超限直接拒绝</b>：先取 {@code MAX_ROWS + 1} 行探超，超出即报错，绝不静默截断——
 *       截断会让运营以为导全了，是最坏的失败方式。</li>
 *   <li><b>状态只取现成文案</b>：订单用 {@link OrderStatus#getLabel()}（管理端口径 `1 待发货`）、
 *       结算用 {@link SettlementView#labelOf(Integer)}，导出层不写 switch。</li>
 * </ul>
 *
 * <p>不导出手机号与收货人：管理端列表本身不下发手机号，CSV 一旦落盘就脱离权限控制。
 */
@Service
public class ExportService {

    /** 单次导出行数上限（不含表头）。 */
    public static final int MAX_ROWS = 5000;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final List<String> ORDER_HEADERS = List.of(
            "orderNo", "status", "statusLabel", "userId",
            "totalAmount", "promotionAmount", "couponAmount", "pointsUsed", "pointsAmount",
            "freightAmount", "payAmount", "refundedAmount",
            "createdAt", "payTime", "shipTime", "shipCompany", "shipNo");

    private static final List<String> ORDER_ITEM_HEADERS = List.of(
            "orderNo", "status", "statusLabel", "userId", "createdAt", "payTime",
            "skuNo", "spuId", "spuName", "skuId", "skuName",
            "quantity", "skuPrice", "originPrice", "flashSaleName", "lineAmount",
            "refundedQuantity", "orderPayAmount", "orderRefundedAmount");

    private static final List<String> SETTLEMENT_HEADERS = List.of(
            "settleNo", "periodStart", "periodEnd", "orderCount",
            "gmv", "refundCount", "refundAmount", "netGmv",
            "commissionRate", "commissionAmount", "settleAmount",
            "statusLabel", "settledBy", "settledAt", "remark");

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SettlementMapper settlementMapper;
    private final CsvCodec csvCodec;

    public ExportService(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                         SettlementMapper settlementMapper, CsvCodec csvCodec) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.settlementMapper = settlementMapper;
        this.csvCodec = csvCodec;
    }

    /**
     * 导出订单流水（一行一单，按 {@code created_at} 过滤，左闭右开）。
     *
     * @param status  订单状态精确筛选，可空；非法值按「非法订单状态」拒绝
     * @param orderNo 订单号模糊，可空（与列表同口径）
     * @param from    起始日期（含），可空
     * @param to      结束日期（含），可空；早于 {@code from} 报错
     */
    public byte[] exportOrders(Integer status, String orderNo, LocalDate from, LocalDate to) {
        checkRange(from, to);
        if (status != null) {
            OrderStatus.of(status);
        }
        String no = orderNo == null || orderNo.isBlank() ? null : orderNo.trim();
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(status != null, Order::getStatus, status)
                .like(no != null, Order::getOrderNo, no)
                .ge(from != null, Order::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Order::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByAsc(Order::getId)
                .last("LIMIT " + (MAX_ROWS + 1));
        List<Order> orders = orderMapper.selectList(wrapper);
        checkRowLimit(orders.size());

        List<List<String>> rows = new ArrayList<>();
        rows.add(ORDER_HEADERS);
        for (Order order : orders) {
            rows.add(List.of(
                    nullToEmpty(order.getOrderNo()),
                    nullToEmpty(order.getStatus()),
                    intLabelOf(order.getStatus()),
                    nullToEmpty(order.getUserId()),
                    money(order.getTotalAmount()),
                    money(order.getPromotionAmount()),
                    money(order.getCouponAmount()),
                    nullToEmpty(order.getPointsUsed()),
                    money(order.getPointsAmount()),
                    money(order.getFreightAmount()),
                    money(order.getPayAmount()),
                    money(order.getRefundedAmount()),
                    time(order.getCreatedAt()),
                    time(order.getPayTime()),
                    time(order.getShipTime()),
                    nullToEmpty(order.getShipCompany()),
                    nullToEmpty(order.getShipNo())));
        }
        return withBom(rows);
    }

    /**
     * 导出订单明细（M53）：一行一条明细，按订单 {@code created_at} 过滤（左闭右开）。
     *
     * <p>排序 {@code 订单 id ASC, 明细 id ASC}——同一单的明细必须相邻，否则文件在 Excel 里无法按单分组。
     * 订单级金额（{@code orderPayAmount} / {@code orderRefundedAmount}）每行重复，方便直接透视求和。
     * {@code refundedQuantity} 只算已完成售后单；不做明细级退款金额分摊（优惠在 SKU 间没有唯一正解）。
     */
    public byte[] exportOrderItems(Integer status, String orderNo, LocalDate from, LocalDate to) {
        checkRange(from, to);
        if (status != null) {
            OrderStatus.of(status);
        }
        String no = orderNo == null || orderNo.isBlank() ? null : orderNo.trim();
        List<OrderItemExportRow> items = orderItemMapper.exportItems(status, no,
                from == null ? null : from.atStartOfDay(),
                to == null ? null : to.plusDays(1).atStartOfDay(),
                MAX_ROWS + 1);
        checkRowLimit(items.size());

        List<List<String>> rows = new ArrayList<>();
        rows.add(ORDER_ITEM_HEADERS);
        for (OrderItemExportRow item : items) {
            rows.add(List.of(
                    nullToEmpty(item.orderNo()),
                    nullToEmpty(item.status()),
                    intLabelOf(item.status()),
                    nullToEmpty(item.userId()),
                    time(item.createdAt()),
                    time(item.payTime()),
                    nullToEmpty(item.skuNo()),
                    nullToEmpty(item.spuId()),
                    nullToEmpty(item.spuName()),
                    nullToEmpty(item.skuId()),
                    nullToEmpty(item.skuName()),
                    nullToEmpty(item.quantity()),
                    money(item.skuPrice()),
                    money(item.originPrice()),
                    nullToEmpty(item.flashSaleName()),
                    money(item.lineAmount()),
                    nullToEmpty(item.refundedQuantity()),
                    money(item.orderPayAmount()),
                    money(item.orderRefundedAmount())));
        }
        return withBom(rows);
    }

    /**
     * 导出结算单（一行一单，按 {@code period_start} 过滤，左闭右开）。
     *
     * @param status 结算状态精确筛选（0 待确认 / 1 已确认 / 2 已作废），可空
     */
    public byte[] exportSettlements(Integer status, LocalDate from, LocalDate to) {
        checkRange(from, to);
        if (status != null && (status < 0 || status > 2)) {
            throw new BizException("非法结算状态：" + status);
        }
        LambdaQueryWrapper<Settlement> wrapper = new LambdaQueryWrapper<Settlement>()
                .eq(status != null, Settlement::getStatus, status)
                .ge(from != null, Settlement::getPeriodStart, from)
                .lt(to != null, Settlement::getPeriodStart, to == null ? null : to.plusDays(1))
                .orderByDesc(Settlement::getPeriodStart)
                .orderByDesc(Settlement::getId)
                .last("LIMIT " + (MAX_ROWS + 1));
        List<Settlement> settlements = settlementMapper.selectList(wrapper);
        checkRowLimit(settlements.size());

        List<List<String>> rows = new ArrayList<>();
        rows.add(SETTLEMENT_HEADERS);
        for (Settlement s : settlements) {
            rows.add(List.of(
                    nullToEmpty(s.getSettleNo()),
                    date(s.getPeriodStart()),
                    date(s.getPeriodEnd()),
                    nullToEmpty(s.getOrderCount()),
                    money(s.getGmv()),
                    nullToEmpty(s.getRefundCount()),
                    money(s.getRefundAmount()),
                    money(s.getNetGmv()),
                    rate(s.getCommissionRate()),
                    money(s.getCommissionAmount()),
                    money(s.getSettleAmount()),
                    SettlementView.labelOf(s.getStatus()),
                    nullToEmpty(s.getSettledBy()),
                    time(s.getSettledAt()),
                    nullToEmpty(s.getRemark())));
        }
        return withBom(rows);
    }

    /** 订单导出文件名：`orders-20261224-1530.csv`。 */
    public String ordersFileName() {
        return CsvDownload.stamped("orders");
    }

    /** 订单明细导出文件名：`order-items-20261224-1530.csv`。 */
    public String orderItemsFileName() {
        return CsvDownload.stamped("order-items");
    }

    /** 结算单导出文件名：`settlements-20261224-1530.csv`。 */
    public String settlementsFileName() {
        return CsvDownload.stamped("settlements");
    }

    private void checkRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
    }

    private void checkRowLimit(int size) {
        if (size > MAX_ROWS) {
            throw new BizException("导出结果超过 " + MAX_ROWS + " 行上限，请缩小时间范围或筛选条件");
        }
    }

    private byte[] withBom(List<List<String>> rows) {
        return (CsvCodec.BOM + csvCodec.build(rows)).getBytes(StandardCharsets.UTF_8);
    }

    /** 订单状态中文（管理端口径）；null 或越界统一「未知」，导出不该因为一条脏数据整单失败。 */
    private String intLabelOf(Integer status) {
        if (status == null) {
            return "未知";
        }
        try {
            return OrderStatus.of(status).getLabel();
        } catch (BizException e) {
            return "未知";
        }
    }

    private String money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 佣金率按库内 `decimal(6,4)` 口径输出 4 位，`0.0500`。 */
    private String rate(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(4, RoundingMode.HALF_UP).toPlainString();
    }

    private String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME);
    }

    private String date(LocalDate value) {
        return value == null ? "" : value.toString();
    }

    private String nullToEmpty(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
