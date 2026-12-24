package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.service.CsvCodec;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.Settlement;
import com.yichen.mall.trade.mapper.OrderItemExportRow;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.SettlementMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 数据导出中心（M52）：列口径、金额/时间/费率格式、状态文案、超限与入参校验。
 */
class ExportServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private SettlementMapper settlementMapper;
    private CsvCodec csvCodec;
    private ExportService exportService;

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        settlementMapper = mock(SettlementMapper.class);
        // 真 CsvCodec：编解码逻辑本身就是被测口径的一部分，不值得 mock
        csvCodec = new CsvCodec();
        exportService = new ExportService(orderMapper, orderItemMapper, settlementMapper, csvCodec);
    }

    private static Order order(String orderNo, int status) {
        Order o = new Order();
        o.setOrderNo(orderNo);
        o.setUserId(7L);
        o.setStatus(status);
        o.setTotalAmount(new BigDecimal("3999"));
        o.setPromotionAmount(new BigDecimal("50"));
        o.setCouponAmount(new BigDecimal("20.5"));
        o.setPointsUsed(1000);
        o.setPointsAmount(new BigDecimal("10"));
        o.setFreightAmount(BigDecimal.ZERO);
        o.setPayAmount(new BigDecimal("3918.5"));
        o.setRefundedAmount(null);
        o.setCreatedAt(LocalDateTime.of(2026, 12, 24, 10, 30, 0));
        o.setPayTime(LocalDateTime.of(2026, 12, 24, 10, 31, 5));
        o.setShipCompany("顺丰");
        o.setShipNo("SF123");
        return o;
    }

    private static Settlement settlement(String settleNo, int status) {
        Settlement s = new Settlement();
        s.setSettleNo(settleNo);
        s.setPeriodStart(LocalDate.of(2026, 11, 1));
        s.setPeriodEnd(LocalDate.of(2026, 12, 1));
        s.setOrderCount(12);
        s.setGmv(new BigDecimal("35999"));
        s.setRefundCount(1);
        s.setRefundAmount(new BigDecimal("3999"));
        s.setNetGmv(new BigDecimal("32000"));
        s.setCommissionRate(new BigDecimal("0.02"));
        s.setCommissionAmount(new BigDecimal("640"));
        s.setSettleAmount(new BigDecimal("31360"));
        s.setStatus(status);
        s.setSettledBy("admin");
        s.setSettledAt(LocalDateTime.of(2026, 12, 24, 16, 0, 38));
        s.setRemark("2026 年 11 月结算, 含大促");
        return s;
    }

    private List<List<String>> parse(byte[] bytes) {
        return csvCodec.parse(new String(bytes, StandardCharsets.UTF_8));
    }

    @Test
    void orderExportHasBomAndSeventeenHeaders() {
        when(orderMapper.selectList(any())).thenReturn(List.of(order("Y1", 1)));

        byte[] body = exportService.exportOrders(null, null, null, null);

        assertThat(body[0]).isEqualTo((byte) 0xEF);
        List<List<String>> rows = parse(body);
        assertThat(rows.get(0)).containsExactly(
                "orderNo", "status", "statusLabel", "userId",
                "totalAmount", "promotionAmount", "couponAmount", "pointsUsed", "pointsAmount",
                "freightAmount", "payAmount", "refundedAmount",
                "createdAt", "payTime", "shipTime", "shipCompany", "shipNo");
        assertThat(rows).hasSize(2);
    }

    @Test
    void orderRowUsesTwoDecimalAndAdminStatusLabel() {
        when(orderMapper.selectList(any())).thenReturn(List.of(order("Y1", 1)));

        List<String> row = parse(exportService.exportOrders(null, null, null, null)).get(1);

        assertThat(row).containsExactly("Y1", "1", "待发货", "7",
                "3999.00", "50.00", "20.50", "1000", "10.00",
                "0.00", "3918.50", "0.00",
                "2026-12-24 10:30:00", "2026-12-24 10:31:05", "",
                "顺丰", "SF123");
    }

    @Test
    void orderRejectsMoreThanMaxRows() {
        List<Order> tooMany = new ArrayList<>();
        for (int i = 0; i <= ExportService.MAX_ROWS; i++) {
            tooMany.add(order("Y" + i, 1));
        }
        when(orderMapper.selectList(any())).thenReturn(tooMany);

        assertThatThrownBy(() -> exportService.exportOrders(null, null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("5000");
    }

    @Test
    void orderRejectsReversedRange() {
        assertThatThrownBy(() -> exportService.exportOrders(null, null,
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("开始日期不能晚于结束日期");
    }

    @Test
    void orderRejectsIllegalStatus() {
        assertThatThrownBy(() -> exportService.exportOrders(9, null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("非法订单状态");
    }

    @Test
    void settlementExportHasFifteenHeadersAndFourDecimalRate() {
        when(settlementMapper.selectList(any())).thenReturn(List.of(settlement("ST1", 1)));

        List<List<String>> rows = parse(exportService.exportSettlements(null, null, null));

        assertThat(rows.get(0)).containsExactly(
                "settleNo", "periodStart", "periodEnd", "orderCount",
                "gmv", "refundCount", "refundAmount", "netGmv",
                "commissionRate", "commissionAmount", "settleAmount",
                "statusLabel", "settledBy", "settledAt", "remark");
        assertThat(rows.get(1)).containsExactly("ST1", "2026-11-01", "2026-12-01", "12",
                "35999.00", "1", "3999.00", "32000.00",
                "0.0200", "640.00", "31360.00",
                "已确认", "admin", "2026-12-24 16:00:38", "2026 年 11 月结算, 含大促");
    }

    @Test
    void settlementRejectsIllegalStatusAndReversedRange() {
        assertThatThrownBy(() -> exportService.exportSettlements(3, null, null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("非法结算状态");
        assertThatThrownBy(() -> exportService.exportSettlements(null,
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("开始日期不能晚于结束日期");
    }

    @Test
    void fileNamesFollowStampedPattern() {
        assertThat(exportService.ordersFileName()).matches("orders-\\d{8}-\\d{4}\\.csv");
        assertThat(exportService.settlementsFileName()).matches("settlements-\\d{8}-\\d{4}\\.csv");
    }

    @Test
    void emptyResultStillEmitsHeaderOnly() {
        when(orderMapper.selectList(any())).thenReturn(List.of());

        List<List<String>> rows = parse(exportService.exportOrders(null, null, null, null));

        assertThat(rows).hasSize(1);
    }
    // ---------- M53 订单明细导出 ----------

    private static OrderItemExportRow item(String orderNo, int status, int qty) {
        return new OrderItemExportRow(orderNo, status, 7L,
                LocalDateTime.of(2026, 12, 24, 10, 30, 0),
                null,
                "SP000001-0001",
                3L, "轻盈跑鞋", 11L, "轻盈跑鞋 42 码 白",
                qty, new BigDecimal("199.9"), new BigDecimal("299"),
                "双十二特惠", new BigDecimal("199.9").multiply(BigDecimal.valueOf(qty)),
                0, new BigDecimal("199.9"), BigDecimal.ZERO);
    }

    @Test
    void orderItemsExportHas19HeadersAndMapsFields() {
        when(orderItemMapper.exportItems(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(item("Y1", 1, 2)));

        String csv = new String(exportService.exportOrderItems(null, null, null, null),
                StandardCharsets.UTF_8);

        assertThat(csv).startsWith(CsvCodec.BOM);
        String[] lines = csv.substring(1).split("\n");
        assertThat(lines[0]).isEqualTo("orderNo,status,statusLabel,userId,createdAt,payTime,"
                + "skuNo,spuId,spuName,skuId,skuName,quantity,skuPrice,originPrice,flashSaleName,"
                + "lineAmount,refundedQuantity,orderPayAmount,orderRefundedAmount");
        assertThat(lines[1]).isEqualTo("Y1,1,待发货,7,2026-12-24 10:30:00,,SP000001-0001,3,轻盈跑鞋,"
                + "11,轻盈跑鞋 42 码 白,2,199.90,299.00,双十二特惠,399.80,0,199.90,0.00");
    }

    @Test
    void orderItemsExportRejectsTooManyRows() {
        List<OrderItemExportRow> many = new ArrayList<>();
        for (int i = 0; i <= ExportService.MAX_ROWS; i++) {
            many.add(item("Y" + i, 1, 1));
        }
        when(orderItemMapper.exportItems(any(), any(), any(), any(), anyInt())).thenReturn(many);

        assertThatThrownBy(() -> exportService.exportOrderItems(null, null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("5000 行上限");
    }

    @Test
    void orderItemsExportRejectsReversedRangeAndIllegalStatus() {
        assertThatThrownBy(() -> exportService.exportOrderItems(null, null,
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BizException.class)
                .hasMessage("开始日期不能晚于结束日期");

        assertThatThrownBy(() -> exportService.exportOrderItems(9, null, null, null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("非法订单状态");
    }
}
