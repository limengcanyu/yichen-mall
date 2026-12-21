package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.OrderPackage;
import com.yichen.mall.trade.entity.ShipTrace;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.OrderPackageMapper;
import com.yichen.mall.trade.mapper.ShipTraceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 物流轨迹服务单测：懒同步节流、终态不拉、幂等落库、legacy 占位与越权口径。
 */
class LogisticsTraceServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long ORDER_ID = 100L;
    private static final Long PACKAGE_ID = 900L;

    private OrderMapper orderMapper;
    private OrderPackageMapper orderPackageMapper;
    private ShipTraceMapper shipTraceMapper;
    private LogisticsChannel channel;
    private LogisticsTraceService service;

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderPackageMapper = mock(OrderPackageMapper.class);
        shipTraceMapper = mock(ShipTraceMapper.class);
        channel = mock(LogisticsChannel.class);
        service = new LogisticsTraceService(orderMapper, orderPackageMapper, shipTraceMapper, channel, 10);
    }

    @Test
    void rejectsOtherUsersOrder() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID + 1));
        BizException ex = assertThrows(BizException.class, () -> service.buyerTraces(USER_ID, ORDER_ID));
        assertEquals("订单不存在", ex.getMessage());
        verify(channel, never()).query(any(), any(), any());
    }

    @Test
    void returnsEmptyWhenNotShipped() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of());
        Map<String, Object> result = service.buyerTraces(USER_ID, ORDER_ID);
        assertEquals(List.of(), result.get("packages"));
        assertEquals(0, result.get("added"));
    }

    @Test
    void lazilySyncsAndPersistsNodes() {
        OrderPackage pack = pack(null, null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(channel.query(eq("顺丰"), eq("SF1234567890"), any())).thenReturn(List.of(
                node(30, "PICKED"), node(24, "TRANSIT"), node(18, "TRANSIT")));
        when(shipTraceMapper.selectList(any()))
                .thenReturn(List.of())
                .thenReturn(List.of(trace(18, "PICKED"), trace(12, "TRANSIT")));
        when(shipTraceMapper.insertIgnore(any(ShipTrace.class))).thenReturn(1);

        Map<String, Object> result = service.buyerTraces(USER_ID, ORDER_ID);

        assertEquals(3, result.get("added"));
        verify(shipTraceMapper, times(3)).insertIgnore(any(ShipTrace.class));
        verify(orderPackageMapper).touchTraceSyncedAt(eq(PACKAGE_ID), any(LocalDateTime.class));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> packages = (List<Map<String, Object>>) result.get("packages");
        assertEquals(1, packages.size());
        assertEquals("TRANSIT", packages.get(0).get("statusCode"));
        assertEquals("运输中", packages.get(0).get("statusText"));
    }

    @Test
    void skipsChannelWithinRefreshWindow() {
        OrderPackage pack = pack(LocalDateTime.now().minusMinutes(2), null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(shipTraceMapper.selectList(any())).thenReturn(List.of(trace(5, "TRANSIT")));

        service.buyerTraces(USER_ID, ORDER_ID);

        verify(channel, never()).query(any(), any(), any());
        verify(shipTraceMapper, never()).insertIgnore(any(ShipTrace.class));
    }

    @Test
    void doesNotMarkSyncedWhenChannelReturnsNothing() {
        OrderPackage pack = pack(null, null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(channel.query(any(), any(), any())).thenReturn(List.of());
        when(shipTraceMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.buyerTraces(USER_ID, ORDER_ID);

        assertEquals(0, result.get("added"));
        verify(orderPackageMapper, never()).touchTraceSyncedAt(any(), any());
    }

    @Test
    void treatsSignedAsTerminal() {
        OrderPackage pack = pack(LocalDateTime.now().minusHours(3), null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(shipTraceMapper.selectList(any())).thenReturn(List.of(trace(1, "SIGNED"), trace(40, "PICKED")));

        Map<String, Object> result = service.syncAll(ORDER_ID);

        verify(channel, never()).query(any(), any(), any());
        assertEquals(0, result.get("added"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> packages = (List<Map<String, Object>>) result.get("packages");
        assertTrue(Boolean.TRUE.equals(packages.get(0).get("signed")));
        assertEquals("已签收", packages.get(0).get("statusText"));
    }

    @Test
    void keepsCacheWhenChannelFails() {
        OrderPackage pack = pack(null, null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(channel.query(any(), any(), any())).thenThrow(new IllegalStateException("渠道超时"));
        when(shipTraceMapper.selectList(any())).thenReturn(List.of(trace(3, "PICKED")));

        Map<String, Object> result = service.buyerTraces(USER_ID, ORDER_ID);

        assertEquals(0, result.get("added"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> packages = (List<Map<String, Object>>) result.get("packages");
        assertEquals("已揽收", packages.get(0).get("statusText"));
    }

    @Test
    void legacyOrderReturnsPlaceholderPackage() {
        Order order = order(USER_ID);
        order.setShipCompany("顺丰");
        order.setShipNo("SF9999999999");
        order.setShipTime(LocalDateTime.now().minusDays(2));
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order);
        when(orderPackageMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.buyerTraces(USER_ID, ORDER_ID);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> packages = (List<Map<String, Object>>) result.get("packages");
        assertEquals(1, packages.size());
        assertTrue(Boolean.TRUE.equals(packages.get(0).get("legacy")));
        assertEquals("历史订单，暂无轨迹", packages.get(0).get("statusText"));
        assertEquals(List.of(), packages.get(0).get("nodes"));
        verify(channel, never()).query(any(), any(), any());
    }

    @Test
    void syncAllForcesChannelEvenWithinWindow() {
        OrderPackage pack = pack(LocalDateTime.now().minusMinutes(1), null);
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID));
        when(orderPackageMapper.selectList(any())).thenReturn(List.of(pack));
        when(channel.query(any(), any(), any())).thenReturn(List.of(node(1, "PICKED")));
        when(shipTraceMapper.selectList(any())).thenReturn(List.of());
        when(shipTraceMapper.insertIgnore(any(ShipTrace.class))).thenReturn(0);

        Map<String, Object> result = service.syncAll(ORDER_ID);

        verify(channel).query(eq("顺丰"), eq("SF1234567890"), any());
        assertEquals(0, result.get("added"));
        assertEquals(1, ((List<?>) result.get("packages")).size());
    }

    @Test
    void statusTextCoversAllCodes() {
        assertEquals("已揽收", LogisticsTraceService.statusText("PICKED"));
        assertEquals("运输中", LogisticsTraceService.statusText("TRANSIT"));
        assertEquals("派送中", LogisticsTraceService.statusText("DELIVERING"));
        assertEquals("已签收", LogisticsTraceService.statusText("SIGNED"));
        assertEquals("异常", LogisticsTraceService.statusText("EXCEPTION"));
        assertEquals("已发货", LogisticsTraceService.statusText("UNKNOWN"));
        assertEquals(5, LogisticsTraceService.priority("SIGNED"));
        assertEquals(0, LogisticsTraceService.priority(null));
    }

    private Order order(Long userId) {
        Order order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNo("YC202612210001");
        order.setUserId(userId);
        return order;
    }

    private OrderPackage pack(LocalDateTime syncedAt, LocalDateTime shipTime) {
        OrderPackage pack = new OrderPackage();
        pack.setId(PACKAGE_ID);
        pack.setOrderId(ORDER_ID);
        pack.setOrderNo("YC202612210001");
        pack.setPackageNo("YC202612210001-P1");
        pack.setSeq(1);
        pack.setCompany("顺丰");
        pack.setTrackingNo("SF1234567890");
        pack.setShipTime(shipTime == null ? LocalDateTime.now().minusHours(2) : shipTime);
        pack.setTraceSyncedAt(syncedAt);
        return pack;
    }

    private LogisticsChannel.TraceNode node(int hoursAgo, String statusCode) {
        return new LogisticsChannel.TraceNode(LocalDateTime.now().minusHours(hoursAgo), statusCode, statusCode, "南阳");
    }

    private ShipTrace trace(int hoursAgo, String statusCode) {
        ShipTrace trace = new ShipTrace();
        trace.setPackageId(PACKAGE_ID);
        trace.setNodeTime(LocalDateTime.now().minusHours(hoursAgo));
        trace.setStatusCode(statusCode);
        trace.setDescription(statusCode);
        return trace;
    }
}
