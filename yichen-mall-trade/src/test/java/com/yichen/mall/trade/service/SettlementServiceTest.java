package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.SettlementCreateRequest;
import com.yichen.mall.trade.dto.SettlementView;
import com.yichen.mall.trade.entity.Settlement;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import com.yichen.mall.trade.mapper.SettlementMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 店铺结算对账单测（M51）：区间校验、重叠拒绝、聚合与佣金口径、状态流转与 0 行回查。
 */
class SettlementServiceTest {

    private SettlementMapper settlementMapper;
    private OrderMapper orderMapper;
    private RefundMapper refundMapper;

    /** LambdaWrapper 需要实体元数据缓存；纯单测没有 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                Settlement.class);
    }

    @BeforeEach
    void setUp() {
        settlementMapper = mock(SettlementMapper.class);
        orderMapper = mock(OrderMapper.class);
        refundMapper = mock(RefundMapper.class);
    }

    private SettlementService service(String rate) {
        return new SettlementService(settlementMapper, orderMapper, refundMapper, new BigDecimal(rate));
    }

    private SettlementCreateRequest request(LocalDate start, LocalDate end) {
        SettlementCreateRequest request = new SettlementCreateRequest();
        request.setPeriodStart(start);
        request.setPeriodEnd(end);
        return request;
    }

    private static Settlement settlement(Long id, int status) {
        Settlement settlement = new Settlement();
        settlement.setId(id);
        settlement.setSettleNo("ST20261224000001");
        settlement.setPeriodStart(LocalDate.of(2026, 11, 1));
        settlement.setPeriodEnd(LocalDate.of(2026, 12, 1));
        settlement.setOrderCount(12);
        settlement.setGmv(new BigDecimal("35999.00"));
        settlement.setRefundCount(1);
        settlement.setRefundAmount(new BigDecimal("3999.00"));
        settlement.setNetGmv(new BigDecimal("32000.00"));
        settlement.setCommissionRate(new BigDecimal("0.0200"));
        settlement.setCommissionAmount(new BigDecimal("640.00"));
        settlement.setSettleAmount(new BigDecimal("31360.00"));
        settlement.setStatus(status);
        return settlement;
    }

    @Test
    void createAggregatesAndSnapshotsAmounts() {
        SettlementService service = service("0.02");
        when(orderMapper.sumPayAmountBetween(any(), any())).thenReturn(new BigDecimal("35999"));
        when(orderMapper.countPaidBetween(any(), any())).thenReturn(12L);
        when(refundMapper.sumRefundedBetween(any(), any())).thenReturn(new BigDecimal("3999"));
        when(refundMapper.countRefundedBetween(any(), any())).thenReturn(1L);
        when(settlementMapper.selectCount(any())).thenReturn(0L);
        when(settlementMapper.insert(any(Settlement.class))).thenReturn(1);

        SettlementView view = service.create(request(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)));

        assertEquals(0, new BigDecimal("35999.00").compareTo(view.gmv()));
        assertEquals(0, new BigDecimal("3999.00").compareTo(view.refundAmount()));
        assertEquals(0, new BigDecimal("32000.00").compareTo(view.netGmv()));
        assertEquals(0, new BigDecimal("640.00").compareTo(view.commissionAmount()));
        assertEquals(0, new BigDecimal("31360.00").compareTo(view.settleAmount()));
        assertEquals(12, view.orderCount());
        assertEquals(1, view.refundCount());
        assertEquals(0, view.status());
        assertEquals("待确认", view.statusLabel());
        assertFalse(view.partial());

        ArgumentCaptor<Settlement> captor = ArgumentCaptor.forClass(Settlement.class);
        verify(settlementMapper).insert(captor.capture());
        Settlement saved = captor.getValue();
        assertEquals(0, saved.getStatus());
        assertEquals(0, new BigDecimal("0.0200").compareTo(saved.getCommissionRate()));
        assertTrue(saved.getSettleNo().startsWith("ST"));
        assertEquals(16, saved.getSettleNo().length());
    }

    @Test
    void createClampsNegativeNetToZero() {
        SettlementService service = service("0.05");
        when(orderMapper.sumPayAmountBetween(any(), any())).thenReturn(new BigDecimal("100.00"));
        when(refundMapper.sumRefundedBetween(any(), any())).thenReturn(new BigDecimal("300.00"));
        when(settlementMapper.selectCount(any())).thenReturn(0L);

        SettlementView view = service.create(request(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)));

        assertEquals(0, BigDecimal.ZERO.compareTo(view.netGmv()));
        assertEquals(0, BigDecimal.ZERO.compareTo(view.commissionAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(view.settleAmount()));
    }

    @Test
    void createMarksPartialWhenPeriodIncludesToday() {
        SettlementService service = service("0");
        LocalDate today = LocalDate.now();
        when(settlementMapper.selectCount(any())).thenReturn(0L);

        SettlementView view = service.create(request(today.minusDays(6), today.plusDays(1)));

        assertTrue(view.partial());
    }

    @Test
    void createRejectsInvalidPeriods() {
        SettlementService service = service("0");
        LocalDate day = LocalDate.of(2026, 11, 1);

        BizException same = assertThrows(BizException.class, () -> service.create(request(day, day)));
        assertTrue(same.getMessage().contains("必须早于"));

        BizException future = assertThrows(BizException.class,
                () -> service.create(request(day, LocalDate.now().plusDays(2))));
        assertTrue(future.getMessage().contains("不能晚于明天"));

        BizException tooLong = assertThrows(BizException.class,
                () -> service.create(request(day, day.plusDays(400))));
        assertTrue(tooLong.getMessage().contains("最长 366 天"));

        BizException empty = assertThrows(BizException.class, () -> service.create(request(null, day)));
        assertTrue(empty.getMessage().contains("不能为空"));

        verify(settlementMapper, never()).insert(any(Settlement.class));
    }

    @Test
    void createRejectsOverlapWithLiveSettlement() {
        SettlementService service = service("0");
        when(settlementMapper.selectOne(any())).thenReturn(settlement(9L, SettlementService.STATUS_CONFIRMED));

        BizException error = assertThrows(BizException.class,
                () -> service.create(request(LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 15))));

        assertTrue(error.getMessage().contains("ST20261224000001"));
        assertTrue(error.getMessage().contains("重叠"));
        verify(settlementMapper, never()).insert(any(Settlement.class));
    }

    @Test
    void createRejectsTooLongRemark() {
        SettlementService service = service("0");
        SettlementCreateRequest request = request(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1));
        request.setRemark("x".repeat(201));

        BizException error = assertThrows(BizException.class, () -> service.create(request));

        assertTrue(error.getMessage().contains("备注最多 200 字"));
    }

    @Test
    void confirmTransitsPendingToConfirmed() {
        SettlementService service = service("0");
        when(settlementMapper.selectById(5L)).thenReturn(settlement(5L, SettlementService.STATUS_PENDING),
                settlement(5L, SettlementService.STATUS_CONFIRMED));
        when(settlementMapper.update(any(), any())).thenReturn(1);

        SettlementView view = service.confirm(5L, "admin");

        assertEquals(1, view.status());
        assertEquals("已确认", view.statusLabel());
        verify(settlementMapper).update(any(), any());
    }

    @Test
    void confirmRejectsAlreadyConfirmed() {
        SettlementService service = service("0");
        when(settlementMapper.selectById(5L)).thenReturn(settlement(5L, SettlementService.STATUS_CONFIRMED));

        BizException error = assertThrows(BizException.class, () -> service.confirm(5L, "admin"));

        assertTrue(error.getMessage().contains("只有待确认的结算单可以确认"));
        verify(settlementMapper, never()).update(any(), any());
    }

    @Test
    void transitReportsRefreshWhenZeroRows() {
        SettlementService service = service("0");
        when(settlementMapper.selectById(5L)).thenReturn(settlement(5L, SettlementService.STATUS_PENDING),
                settlement(5L, SettlementService.STATUS_CONFIRMED));
        when(settlementMapper.update(any(), any())).thenReturn(0);

        BizException error = assertThrows(BizException.class, () -> service.confirm(5L, "admin"));

        assertTrue(error.getMessage().contains("请刷新后重试"));
    }

    @Test
    void voidOneAllowsBlankRemarkAndRejectsMissing() {
        SettlementService service = service("0");
        when(settlementMapper.selectById(6L)).thenReturn(settlement(6L, SettlementService.STATUS_PENDING),
                settlement(6L, SettlementService.STATUS_VOID));
        when(settlementMapper.update(any(), any())).thenReturn(1);
        when(settlementMapper.selectById(7L)).thenReturn(null);

        SettlementView view = service.voidOne(6L, "admin", "   ");
        assertEquals(2, view.status());
        assertEquals("已作废", view.statusLabel());

        BizException missing = assertThrows(BizException.class, () -> service.detail(7L));
        assertTrue(missing.getMessage().contains("结算单不存在"));
    }

    @Test
    void pagePassesThroughRecords() {
        SettlementService service = service("0");
        Page<Settlement> page = new Page<>(1, 20);
        page.setRecords(List.of(settlement(1L, SettlementService.STATUS_PENDING)));
        page.setTotal(1);
        when(settlementMapper.selectPage(any(), any(Wrapper.class))).thenReturn(page);

        PageResult<SettlementView> result = service.page(null, null, null, 0, 0);

        assertEquals(1L, result.getTotal().longValue());
        assertEquals(1, result.getRecords().size());
        assertNull(result.getRecords().get(0).settledBy());
    }

    @Test
    void normalizeRateClampsIllegalValues() {
        assertEquals(new BigDecimal("0.0000"), SettlementService.normalizeRate(null));
        assertEquals(new BigDecimal("0.0000"), SettlementService.normalizeRate(new BigDecimal("-0.1")));
        assertEquals(new BigDecimal("0.0000"), SettlementService.normalizeRate(new BigDecimal("1.5")));
        assertEquals(new BigDecimal("0.0235"), SettlementService.normalizeRate(new BigDecimal("0.0235")));
        assertEquals(new BigDecimal("0.0250"), SettlementService.normalizeRate(new BigDecimal("0.025")));
    }

    @Test
    void viewLabelsAndLastDay() {
        assertEquals("待确认", SettlementView.labelOf(0));
        assertEquals("已确认", SettlementView.labelOf(1));
        assertEquals("已作废", SettlementView.labelOf(2));
        assertEquals("未知", SettlementView.labelOf(9));
        assertEquals("未知", SettlementView.labelOf(null));
        assertEquals(LocalDate.of(2026, 11, 30), SettlementView.lastDay(LocalDate.of(2026, 12, 1)));
        assertNull(SettlementView.lastDay(null));

        SettlementView view = SettlementView.of(settlement(1L, 0), false);
        assertEquals("待确认", view.statusLabel());
        assertNull(view.createdAt());
    }
}
