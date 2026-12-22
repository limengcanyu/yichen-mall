package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.entity.ReturnTrace;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.mapper.ReturnTraceMapper;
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
 * 退货物流轨迹服务单测（M38）：可查条件、懒同步节流、收货终态、幂等落库、异常兜底与越权口径。
 */
class ReturnTraceServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long REFUND_ID = 300L;

    private RefundMapper refundMapper;
    private ReturnTraceMapper returnTraceMapper;
    private LogisticsChannel channel;
    private ReturnTraceService service;

    @BeforeEach
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        returnTraceMapper = mock(ReturnTraceMapper.class);
        channel = mock(LogisticsChannel.class);
        service = new ReturnTraceService(refundMapper, returnTraceMapper, channel, 10);
    }

    @Test
    void rejectsOtherUsersRefund() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(refund(USER_ID + 1, 2, "YT1", null, null));
        BizException ex = assertThrows(BizException.class, () -> service.buyerTraces(USER_ID, REFUND_ID));
        assertEquals("售后单不存在", ex.getMessage());
        verify(channel, never()).query(any(), any(), any());
    }

    @Test
    void rejectsMissingRefundOnAdminSide() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.adminTraces(REFUND_ID));
        assertEquals("售后单不存在", ex.getMessage());
    }

    @Test
    void onlyRefundNeedsNoReturn() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(refund(USER_ID, 1, null, null, null));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        assertEquals(false, result.get("trackable"));
        assertEquals("仅退款无需寄回", result.get("statusText"));
        assertEquals(List.of(), result.get("nodes"));
        verify(channel, never()).query(any(), any(), any());
    }

    @Test
    void waitsWhenTrackingNoMissing() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(refund(USER_ID, 2, "  ", null, null));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        assertEquals("尚未填写退货单号", result.get("statusText"));
        verify(channel, never()).query(any(), any(), any());
    }

    @Test
    void waitsWhenReturnTimeMissing() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(refund(USER_ID, 2, "YT1234567890", null, null));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        assertEquals(false, result.get("trackable"));
        assertEquals("等待买家寄出", result.get("statusText"));
        verify(channel, never()).query(any(), any(), any());
    }

    @Test
    void lazilySyncsAndPersistsNodes() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(USER_ID, 2, "YT1234567890", LocalDateTime.now().minusHours(3), null));
        when(channel.query(eq("圆通速递"), eq("YT1234567890"), any())).thenReturn(List.of(
                node(30, "PICKED"), node(24, "TRANSIT"), node(18, "DELIVERING")));
        when(returnTraceMapper.selectList(any()))
                .thenReturn(List.of())
                .thenReturn(List.of(trace(30, "PICKED"), trace(18, "DELIVERING")));
        when(returnTraceMapper.insertIgnore(any(ReturnTrace.class))).thenReturn(1);

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        assertEquals(3, result.get("added"));
        verify(returnTraceMapper, times(3)).insertIgnore(any(ReturnTrace.class));
        verify(refundMapper).touchReturnTraceSyncedAt(eq(REFUND_ID), any(LocalDateTime.class));
        assertEquals("DELIVERING", result.get("statusCode"));
        assertEquals("派送中", result.get("statusText"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) result.get("nodes");
        assertEquals(2, nodes.size());
        // 倒序：最新的节点在前
        assertEquals("DELIVERING", nodes.get(0).get("statusCode"));
    }

    @Test
    void skipsChannelWithinRefreshWindow() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(
                refund(USER_ID, 2, "YT1234567890", LocalDateTime.now().minusHours(3), null,
                        LocalDateTime.now().minusMinutes(2)));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of(trace(20, "TRANSIT")));

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        verify(channel, never()).query(any(), any(), any());
        verify(returnTraceMapper, never()).insertIgnore(any(ReturnTrace.class));
        assertEquals("运输中", result.get("statusText"));
    }

    @Test
    void alwaysSyncsWhenRefreshMinutesDisabled() {
        ReturnTraceService noThrottle = new ReturnTraceService(refundMapper, returnTraceMapper, channel, 0);
        when(refundMapper.selectById(REFUND_ID)).thenReturn(
                refund(USER_ID, 2, "YT1234567890", LocalDateTime.now().minusHours(3), null,
                        LocalDateTime.now().minusMinutes(1)));
        when(channel.query(any(), any(), any())).thenReturn(List.of(node(1, "PICKED")));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of());
        when(returnTraceMapper.insertIgnore(any(ReturnTrace.class))).thenReturn(1);

        noThrottle.buyerTraces(USER_ID, REFUND_ID);

        verify(channel).query(any(), any(), any());
    }

    @Test
    void treatsReceivedAsTerminal() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(
                refund(USER_ID, 2, "YT1234567890", LocalDateTime.now().minusHours(40),
                        LocalDateTime.now().minusHours(1)));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of(trace(38, "SIGNED"), trace(45, "PICKED")));

        Map<String, Object> result = service.sync(REFUND_ID);

        verify(channel, never()).query(any(), any(), any());
        assertEquals(0, result.get("added"));
        assertTrue(Boolean.TRUE.equals(result.get("received")));
        assertEquals("SIGNED", result.get("statusCode"));
        assertEquals("商家已签收", result.get("statusText"));
    }

    @Test
    void doesNotMarkSyncedWhenChannelReturnsNothing() {
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(refund(USER_ID, 2, "YT1234567890", LocalDateTime.now().minusMinutes(1), null));
        when(channel.query(any(), any(), any())).thenReturn(List.of());
        when(returnTraceMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        assertEquals(0, result.get("added"));
        assertEquals("已寄出，等待揽收", result.get("statusText"));
        verify(refundMapper, never()).touchReturnTraceSyncedAt(any(), any());
    }

    @Test
    void keepsCacheWhenChannelFails() {
        when(refundMapper.selectById(REFUND_ID)).thenReturn(
                refund(USER_ID, 3, "JD9876543210", LocalDateTime.now().minusHours(5), null));
        when(channel.query(any(), any(), any())).thenThrow(new IllegalStateException("渠道超时"));
        when(returnTraceMapper.selectList(any())).thenReturn(List.of(trace(4, "TRANSIT")));

        Map<String, Object> result = service.buyerTraces(USER_ID, REFUND_ID);

        assertEquals(0, result.get("added"));
        assertEquals("运输中", result.get("statusText"));
        verify(refundMapper, never()).touchReturnTraceSyncedAt(any(), any());
    }

    @Test
    void statusTextCoversAllCodes() {
        assertEquals("买家已寄出", ReturnTraceService.statusText("PICKED"));
        assertEquals("运输中", ReturnTraceService.statusText("TRANSIT"));
        assertEquals("派送中", ReturnTraceService.statusText("DELIVERING"));
        assertEquals("商家已签收", ReturnTraceService.statusText("SIGNED"));
        assertEquals("异常", ReturnTraceService.statusText("EXCEPTION"));
        assertEquals("已寄出", ReturnTraceService.statusText("UNKNOWN"));
    }

    private Refund refund(Long userId, Integer type, String trackingNo,
                          LocalDateTime returnTime, LocalDateTime receiveTime) {
        return refund(userId, type, trackingNo, returnTime, receiveTime, null);
    }

    private Refund refund(Long userId, Integer type, String trackingNo, LocalDateTime returnTime,
                          LocalDateTime receiveTime, LocalDateTime syncedAt) {
        Refund refund = new Refund();
        refund.setId(REFUND_ID);
        refund.setRefundNo("RF202612220001");
        refund.setOrderId(100L);
        refund.setUserId(userId);
        refund.setRefundType(type);
        refund.setReturnCompany("圆通速递");
        refund.setReturnTrackingNo(trackingNo);
        refund.setReturnTime(returnTime);
        refund.setReceiveTime(receiveTime);
        refund.setReturnTraceSyncedAt(syncedAt);
        return refund;
    }

    private LogisticsChannel.TraceNode node(int hoursAgo, String statusCode) {
        return new LogisticsChannel.TraceNode(
                LocalDateTime.now().minusHours(hoursAgo), statusCode, statusCode, "南阳");
    }

    private ReturnTrace trace(int hoursAgo, String statusCode) {
        ReturnTrace trace = new ReturnTrace();
        trace.setRefundId(REFUND_ID);
        trace.setNodeTime(LocalDateTime.now().minusHours(hoursAgo));
        trace.setStatusCode(statusCode);
        trace.setDescription(statusCode);
        return trace;
    }
}
