package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.BatchRefundItem;
import com.yichen.mall.trade.dto.BatchRefundRejectRequest;
import com.yichen.mall.trade.dto.BatchRefundRequest;
import com.yichen.mall.trade.dto.BatchRefundResult;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.entity.Refund;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 售后批量处理单测。
 *
 * <p>锁定五条不变量：动作只碰对应状态、状态不符是 SKIPPED 而不是 FAILED、
 * 单笔业务异常不中断整批、结果三数自洽、成功单的 statusAfter 与文案按真实结果状态生成。
 */
class BatchRefundServiceTest {

    private static final String OPERATOR = "admin";

    private RefundService refundService;
    private BatchRefundService service;

    @BeforeEach
    void setUp() {
        refundService = mock(RefundService.class);
        service = new BatchRefundService(refundService);
    }

    @Test
    void approveRejectsEmptyIds() {
        BizException e = assertThrows(BizException.class, () -> service.approve(request(List.of()), OPERATOR));
        assertEquals("请选择要处理的售后单", e.getMessage());
        verify(refundService, never()).loadByIds(anyCollection());
    }

    @Test
    void approveRejectsNullIds() {
        BizException e = assertThrows(BizException.class, () -> service.approve(request(null), OPERATOR));
        assertEquals("请选择要处理的售后单", e.getMessage());
    }

    @Test
    void approveRejectsMoreThanFifty() {
        List<Long> ids = new ArrayList<>();
        for (long i = 1; i <= 51; i++) {
            ids.add(i);
        }
        BizException e = assertThrows(BizException.class, () -> service.approve(request(ids), OPERATOR));
        assertEquals("一次最多处理 50 单", e.getMessage());
        verify(refundService, never()).loadByIds(anyCollection());
    }

    @Test
    void approveDeduplicatesAndKeepsOrder() {
        when(refundService.loadByIds(anyCollection())).thenAnswer(inv -> snapshot(
                Map.of(1L, 0, 2L, 0, 3L, 0), inv.getArgument(0)));

        BatchRefundResult result = service.approve(request(Arrays.asList(3L, 1L, 3L, 2L, null)), OPERATOR);

        assertEquals(3, result.getRequested());
        assertEquals(List.of(3L, 1L, 2L), result.getItems().stream().map(BatchRefundItem::getId).toList());
        ArgumentCaptor<Collection<Long>> captor = idsCaptor();
        verify(refundService, org.mockito.Mockito.atLeastOnce()).loadByIds(captor.capture());
        assertEquals(List.of(3L, 1L, 2L), new ArrayList<>(captor.getAllValues().get(0)));
    }

    @Test
    void approveSkipsNonPendingAndFailsMissing() {
        when(refundService.loadByIds(anyCollection())).thenAnswer(inv -> snapshot(
                Map.of(11L, 0, 12L, 1), inv.getArgument(0)));

        BatchRefundResult result = service.approve(request(List.of(11L, 12L, 13L)), OPERATOR);

        assertEquals(1, result.getSucceeded());
        assertEquals(1, result.getSkipped());
        assertEquals(1, result.getFailed());
        BatchRefundItem skipped = byId(result, 12L);
        assertEquals(BatchRefundItem.SKIPPED, skipped.getResult());
        assertEquals(1, skipped.getStatusAfter());
        assertTrue(skipped.getMessage().contains("「已退款」"));
        assertTrue(skipped.getMessage().contains("「待审核」"));
        assertEquals("售后单不存在", byId(result, 13L).getMessage());
        verify(refundService, never()).approve(12L, OPERATOR);
        verify(refundService, never()).approve(13L, OPERATOR);
    }

    @Test
    void approveKeepsGoingAfterBizException() {
        when(refundService.loadByIds(anyCollection())).thenAnswer(inv -> snapshot(
                Map.of(21L, 0, 22L, 0), inv.getArgument(0)));
        doThrow(new BizException("超出可退金额，请刷新后重试")).when(refundService).approve(21L, OPERATOR);

        BatchRefundResult result = service.approve(request(List.of(21L, 22L)), OPERATOR);

        assertEquals(BatchRefundItem.FAILED, byId(result, 21L).getResult());
        assertEquals("超出可退金额，请刷新后重试", byId(result, 21L).getMessage());
        assertEquals(BatchRefundItem.SUCCESS, byId(result, 22L).getResult());
        verify(refundService).approve(22L, OPERATOR);
    }

    @Test
    void approveMasksUnknownRuntimeException() {
        when(refundService.loadByIds(anyCollection())).thenAnswer(inv -> snapshot(
                Map.of(31L, 0), inv.getArgument(0)));
        doThrow(new IllegalStateException("boom")).when(refundService).approve(31L, OPERATOR);

        BatchRefundResult result = service.approve(request(List.of(31L)), OPERATOR);

        assertEquals(BatchRefundItem.FAILED, byId(result, 31L).getResult());
        assertEquals("处理失败，请稍后重试", byId(result, 31L).getMessage());
    }

    @Test
    void approveFillsStatusAfterAndMessageFromReRead() {
        when(refundService.loadByIds(anyCollection()))
                .thenReturn(snapshot(Map.of(41L, 0, 42L, 0), List.of(41L, 42L)))
                .thenReturn(snapshot(Map.of(41L, 1, 42L, 4), List.of(41L, 42L)));

        BatchRefundResult result = service.approve(request(List.of(41L, 42L)), OPERATOR);

        assertEquals("已退款", byId(result, 41L).getMessage());
        assertEquals(1, byId(result, 41L).getStatusAfter());
        assertEquals("已同意，等待买家退货", byId(result, 42L).getMessage());
        assertEquals(4, byId(result, 42L).getStatusAfter());
    }

    @Test
    void receiveOnlyTouchesWaitReceive() {
        when(refundService.loadByIds(anyCollection())).thenAnswer(inv -> snapshot(
                Map.of(51L, 5, 52L, 4, 53L, 8), inv.getArgument(0)));

        BatchRefundResult result = service.receive(request(List.of(51L, 52L, 53L)), OPERATOR);

        assertEquals(1, result.getSucceeded());
        assertEquals(2, result.getSkipped());
        verify(refundService).receive(51L, OPERATOR);
        verify(refundService, never()).receive(52L, OPERATOR);
        verify(refundService, never()).receive(53L, OPERATOR);
        assertTrue(byId(result, 52L).getMessage().contains("「待商家收货」"));
    }

    @Test
    void receiveReportsDiffPayState() {
        when(refundService.loadByIds(anyCollection()))
                .thenReturn(snapshot(Map.of(61L, 5), List.of(61L)))
                .thenReturn(snapshot(Map.of(61L, 8), List.of(61L)));

        BatchRefundResult result = service.receive(request(List.of(61L)), OPERATOR);

        assertEquals(8, byId(result, 61L).getStatusAfter());
        assertEquals("已确认收货，等待买家补款", byId(result, 61L).getMessage());
    }

    @Test
    void rejectRequiresTwoToTwoHundredChars() {
        BatchRefundRejectRequest one = new BatchRefundRejectRequest();
        one.setIds(List.of(1L));
        one.setRejectReason("短");
        assertEquals("拒绝理由需 2~200 字",
                assertThrows(BizException.class, () -> service.reject(one, OPERATOR)).getMessage());

        BatchRefundRejectRequest blank = new BatchRefundRejectRequest();
        blank.setIds(List.of(1L));
        blank.setRejectReason("   ");
        assertThrows(BizException.class, () -> service.reject(blank, OPERATOR));

        BatchRefundRejectRequest tooLong = new BatchRefundRejectRequest();
        tooLong.setIds(List.of(1L));
        tooLong.setRejectReason("x".repeat(201));
        assertEquals("拒绝理由需 2~200 字",
                assertThrows(BizException.class, () -> service.reject(tooLong, OPERATOR)).getMessage());

        verify(refundService, never()).loadByIds(anyCollection());
    }

    @Test
    void rejectTrimsReasonAndOnlyHandlesPending() {
        BatchRefundRejectRequest req = new BatchRefundRejectRequest();
        req.setIds(List.of(71L));
        req.setRejectReason("  已超过售后期限  ");
        when(refundService.loadByIds(anyCollection()))
                .thenReturn(snapshot(Map.of(71L, 0), List.of(71L)))
                .thenReturn(snapshot(Map.of(71L, 2), List.of(71L)));

        BatchRefundResult result = service.reject(req, OPERATOR);

        ArgumentCaptor<RefundRejectRequest> captor = ArgumentCaptor.forClass(RefundRejectRequest.class);
        verify(refundService).reject(eq(71L), captor.capture(), eq(OPERATOR));
        assertEquals("已超过售后期限", captor.getValue().getRejectReason());
        assertEquals("已拒绝", byId(result, 71L).getMessage());
    }

    @Test
    void resultCountsAlwaysAddUp() {
        when(refundService.loadByIds(anyCollection())).thenAnswer(inv -> snapshot(
                Map.of(81L, 0, 82L, 1), inv.getArgument(0)));
        doThrow(new BizException("渠道失败")).when(refundService).approve(81L, OPERATOR);

        BatchRefundResult result = service.approve(request(List.of(81L, 82L, 83L)), OPERATOR);

        assertEquals(result.getRequested(),
                result.getSucceeded() + result.getSkipped() + result.getFailed());
        assertNull(byId(result, 83L).getStatusAfter());
    }

    private static BatchRefundItem byId(BatchRefundResult result, long id) {
        return result.getItems().stream().filter(i -> i.getId() == id).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Collection<Long>> idsCaptor() {
        return ArgumentCaptor.forClass(Collection.class);
    }

    private static BatchRefundRequest request(List<Long> ids) {
        BatchRefundRequest request = new BatchRefundRequest();
        request.setIds(ids);
        return request;
    }

    private static Map<Long, Refund> snapshot(Map<Long, Integer> states, Collection<Long> asked) {
        Map<Long, Refund> map = new LinkedHashMap<>();
        for (Long id : asked) {
            Integer status = states.get(id);
            if (status == null) {
                continue;
            }
            Refund refund = new Refund();
            refund.setId(id);
            refund.setRefundNo("RF" + id);
            refund.setStatus(status);
            map.put(id, refund);
        }
        return map;
    }
}
