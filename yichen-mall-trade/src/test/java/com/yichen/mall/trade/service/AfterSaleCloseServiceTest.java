package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Refund;
import com.yichen.mall.trade.enums.RefundStatus;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.support.ReturnTimeoutWindow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 售后超时关闭编排单测（M86）：锁定「dryRun 只读不出 UPDATE」「预检不合规就是 SKIPPED」
 * 「事务失败只记一行 FAILED」「SQL 粗筛结果仍要过一遍窗口复核」四条行为。
 */
class AfterSaleCloseServiceTest {

    private static final Long REFUND_ID = 900L;

    private RefundMapper refundMapper;
    private RefundService refundService;
    private AfterSaleCloseService service;

    @BeforeEach
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        refundService = mock(RefundService.class);
        service = new AfterSaleCloseService(refundMapper, refundService, new ReturnTimeoutWindow(7));
    }

    @Test
    void dryRunReportsWithoutWriting() {
        // 8 天前进 4：到期日是昨天，滞期 1 天
        when(refundMapper.selectExpiredWaitReturn(any()))
                .thenReturn(List.of(waitReturn(LocalDateTime.now().minusDays(8))));
        when(refundService.typeLabel(anyInt())).thenReturn("退货退款");

        Map<String, Object> result = service.autoClose(true);

        assertTrue((Boolean) result.get("dryRun"));
        assertEquals(1, result.get("scanned"));
        assertEquals(1, result.get("closeable"));
        assertEquals(0, result.get("closed"));
        assertEquals(7, result.get("timeoutDays"));
        Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("items")).get(0);
        assertFalse(item.containsKey("result"));
        assertEquals("超过 7 天未寄回商品，系统自动关闭", item.get("reason"));
        assertEquals(1L, item.get("overdueDays"));
        verify(refundMapper, never()).selectById(anyLong());
        verify(refundService, never()).closeTimeout(anyLong(), anyString());
    }

    @Test
    void executeClosesAndCounts() {
        when(refundMapper.selectExpiredWaitReturn(any()))
                .thenReturn(List.of(waitReturn(LocalDateTime.now().minusDays(9))));
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(waitReturn(LocalDateTime.now().minusDays(9)));
        when(refundService.typeLabel(anyInt())).thenReturn("退货退款");

        Map<String, Object> result = service.autoClose(false);

        assertEquals(1, result.get("closed"));
        Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("items")).get(0);
        assertEquals(AfterSaleCloseService.RESULT_SUCCESS, item.get("result"));
        verify(refundService).closeTimeout(eq(REFUND_ID), anyString());
    }

    @Test
    void precheckMismatchIsSkippedWithoutUpdate() {
        when(refundMapper.selectExpiredWaitReturn(any()))
                .thenReturn(List.of(waitReturn(LocalDateTime.now().minusDays(9))));
        Refund moved = waitReturn(LocalDateTime.now().minusDays(9));
        moved.setStatus(RefundStatus.WAIT_RECEIVE.getCode());
        when(refundMapper.selectById(REFUND_ID)).thenReturn(moved);
        when(refundService.typeLabel(anyInt())).thenReturn("退货退款");

        Map<String, Object> result = service.autoClose(false);

        assertEquals(0, result.get("closed"));
        Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("items")).get(0);
        assertEquals(AfterSaleCloseService.RESULT_SKIPPED, item.get("result"));
        verify(refundService, never()).closeTimeout(anyLong(), anyString());
    }

    @Test
    void transactionFailureIsRecordedAsFailed() {
        when(refundMapper.selectExpiredWaitReturn(any()))
                .thenReturn(List.of(waitReturn(LocalDateTime.now().minusDays(9))));
        when(refundMapper.selectById(REFUND_ID))
                .thenReturn(waitReturn(LocalDateTime.now().minusDays(9)));
        when(refundService.typeLabel(anyInt())).thenReturn("退货退款");
        when(refundService.closeTimeout(anyLong(), anyString()))
                .thenThrow(new BizException("售后单状态已变更，请刷新后重试"));

        Map<String, Object> result = service.autoClose(false);

        assertEquals(0, result.get("closed"));
        Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("items")).get(0);
        assertEquals(AfterSaleCloseService.RESULT_FAILED, item.get("result"));
    }

    @Test
    void sqlPreFilterIsRecheckedByWindow() {
        // SQL 粗筛放回来的单，锚点其实还没到期（今天才进 4 的第 7 天），窗口复核必须挡掉
        when(refundMapper.selectExpiredWaitReturn(any()))
                .thenReturn(List.of(waitReturn(LocalDateTime.now())));

        Map<String, Object> result = service.autoClose(false);

        assertEquals(1, result.get("scanned"));
        assertEquals(0, result.get("closeable"));
        assertEquals(0, result.get("closed"));
        verify(refundService, never()).closeTimeout(anyLong(), anyString());
    }

    @Test
    void disabledWindowNeverScans() {
        service = new AfterSaleCloseService(refundMapper, refundService, new ReturnTimeoutWindow(0));

        Map<String, Object> result = service.autoClose(false);

        assertEquals(0, result.get("scanned"));
        assertEquals(0, result.get("closeable"));
        assertEquals(0, result.get("closed"));
        verify(refundMapper, never()).selectExpiredWaitReturn(any());
        verify(refundService, never()).closeTimeout(anyLong(), anyString());
    }

    private Refund waitReturn(LocalDateTime auditTime) {
        Refund refund = new Refund();
        refund.setId(REFUND_ID);
        refund.setRefundNo("RF20270101000001");
        refund.setOrderNo("OM20270101000001");
        refund.setRefundType(RefundService.TYPE_RETURN_REFUND);
        refund.setStatus(RefundStatus.WAIT_RETURN.getCode());
        refund.setQuantityTotal(1);
        refund.setAmount(new BigDecimal("99.00"));
        refund.setAuditTime(auditTime);
        refund.setUpdatedAt(auditTime);
        return refund;
    }
}
