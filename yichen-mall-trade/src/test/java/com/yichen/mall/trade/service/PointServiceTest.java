package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.entity.PointAccount;
import com.yichen.mall.trade.entity.PointLog;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.PointAccountMapper;
import com.yichen.mall.trade.mapper.PointLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 积分服务单测（M32）：锁定「冻结条件更新、抵扣取整、发放按倍率、整单退款回退」四条口径。
 *
 * <p>数据库唯一键与并发冻结的最终一致性由 e2e 兜底，这里只钉服务层的算法与调用顺序。
 */
class PointServiceTest {

    private static final Long MEMBER_ID = 7L;
    private static final int RATE = 100;

    private PointAccountMapper accountMapper;
    private PointLogMapper logMapper;
    private OrderMapper orderMapper;
    private MemberLevelService memberLevelService;
    private PointService service;

    @BeforeEach
    void setUp() {
        accountMapper = mock(PointAccountMapper.class);
        logMapper = mock(PointLogMapper.class);
        orderMapper = mock(OrderMapper.class);
        memberLevelService = mock(MemberLevelService.class);
        when(memberLevelService.rateOf(anyLong())).thenReturn(BigDecimal.ONE);
        service = new PointService(accountMapper, logMapper, orderMapper, memberLevelService, RATE, true);
    }

    private PointAccount account(long points, long locked, long growth) {
        PointAccount account = new PointAccount();
        account.setMemberId(MEMBER_ID);
        account.setPoints(points);
        account.setLockedPoints(locked);
        account.setGrowth(growth);
        return account;
    }

    private Order paidOrder(long pointsUsed, int earned, String pay, String freight) {
        Order order = new Order();
        order.setId(100L);
        order.setOrderNo("YC20260101001");
        order.setUserId(MEMBER_ID);
        order.setPointsUsed((int) pointsUsed);
        order.setEarnedPoints(earned);
        order.setPayAmount(new BigDecimal(pay));
        order.setFreightAmount(new BigDecimal(freight));
        return order;
    }

    @Test
    void grantCommentRewardAddsPointsAndWritesTypeFive() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(120, 0, 0));
        when(accountMapper.earn(MEMBER_ID, 30L, 0L)).thenReturn(1);

        int granted = service.grantCommentReward(MEMBER_ID, 30, "YC20260101001", "评价奖励（带图）");

        assertEquals(30, granted);
        verify(accountMapper).earn(MEMBER_ID, 30L, 0L);
        ArgumentCaptor<PointLog> cap = ArgumentCaptor.forClass(PointLog.class);
        verify(logMapper).insert(cap.capture());
        assertEquals(PointLog.TYPE_COMMENT, cap.getValue().getType());
        assertEquals(30L, cap.getValue().getPoints().longValue());
        assertEquals("YC20260101001", cap.getValue().getOrderNo());
    }

    @Test
    void grantCommentRewardSkipsGuest() {
        assertEquals(0, service.grantCommentReward(-9L, 30, "YC1", "评价奖励"));
        verify(accountMapper, never()).earn(anyLong(), anyLong(), anyLong());
        verify(logMapper, never()).insert(any(PointLog.class));
    }

    @Test
    void grantCommentRewardSkipsZeroPoints() {
        assertEquals(0, service.grantCommentReward(MEMBER_ID, 0, "YC1", "评价奖励"));
        verify(accountMapper, never()).earn(anyLong(), anyLong(), anyLong());
    }

    @Test
    void grantCommentRewardSkipsWhenPointsDisabled() {
        PointService disabled = new PointService(accountMapper, logMapper, orderMapper, memberLevelService, RATE, false);

        assertEquals(0, disabled.grantCommentReward(MEMBER_ID, 30, "YC1", "评价奖励"));
        verify(accountMapper, never()).earn(anyLong(), anyLong(), anyLong());
    }

    @Test
    void grantCommentRewardSwallowsAccountFailure() {
        when(accountMapper.earn(anyLong(), anyLong(), anyLong())).thenThrow(new IllegalStateException("db down"));

        assertEquals(0, service.grantCommentReward(MEMBER_ID, 30, "YC1", "评价奖励"));
        verify(logMapper, never()).insert(any(PointLog.class));
    }

    @Test
    void availableSubtractsLockedPoints() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(1200, 200, 300));
        assertEquals(1000L, service.available(MEMBER_ID));
    }

    @Test
    void availableIsZeroForGuest() {
        assertEquals(0L, service.available(-9L));
        assertEquals(0L, service.available(null));
        verify(accountMapper, never()).selectByMember(anyLong());
    }

    @Test
    void viewExposesLevelAndProgress() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(1200, 200, 1200));
        com.yichen.mall.trade.entity.MemberLevel silver = new com.yichen.mall.trade.entity.MemberLevel();
        silver.setCode("SILVER");
        silver.setName("银卡会员");
        silver.setGrowthMin(1000L);
        silver.setPointRate(new BigDecimal("1.20"));
        com.yichen.mall.trade.entity.MemberLevel gold = new com.yichen.mall.trade.entity.MemberLevel();
        gold.setCode("GOLD");
        gold.setName("金卡会员");
        gold.setGrowthMin(5000L);
        gold.setPointRate(new BigDecimal("1.50"));
        when(memberLevelService.levelOf(1200)).thenReturn(silver);
        when(memberLevelService.nextLevelOf(1200)).thenReturn(gold);

        Map<String, Object> view = service.view(MEMBER_ID);

        assertEquals(1200L, view.get("points"));
        assertEquals(200L, view.get("lockedPoints"));
        assertEquals(1000L, view.get("availablePoints"));
        assertEquals("SILVER", view.get("levelCode"));
        assertEquals("GOLD", view.get("nextLevelCode"));
        assertEquals(3800L, view.get("growthGap"));
        // (1200 − 1000) / (5000 − 1000) = 5%
        assertEquals(5, view.get("progress"));
    }

    @Test
    void viewOfTopLevelHasNoNextTier() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(0, 0, 99999));
        when(memberLevelService.levelOf(99999)).thenReturn(null);
        when(memberLevelService.nextLevelOf(99999)).thenReturn(null);
        Map<String, Object> view = service.view(MEMBER_ID);
        assertNull(view.get("nextLevelCode"));
        assertEquals(100, view.get("progress"));
    }

    @Test
    void normalizeUsedRoundsDownToRateMultiple() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(5000, 0, 0));
        // 250 → 200；上限由商品额决定（1000 元最多抵 999 元 = 99900 分），不触顶
        assertEquals(200L, service.normalizeUsed(MEMBER_ID, new BigDecimal("1000.00"), 250));
        assertEquals(0L, service.normalizeUsed(MEMBER_ID, new BigDecimal("1000.00"), 99));
        assertEquals(0L, service.normalizeUsed(MEMBER_ID, new BigDecimal("1000.00"), null));
    }

    @Test
    void normalizeUsedCapsByAmountAndBalance() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(150, 0, 0));
        // 商品额 10.00 → 最多抵 9.99 → 整元 9 元 = 900 分，但余额只有 150
        assertEquals(100L, service.normalizeUsed(MEMBER_ID, new BigDecimal("10.00"), 900));
    }

    @Test
    void normalizeUsedRejectsGuestWhenRequested() {
        BizException e = assertThrows(BizException.class,
                () -> service.normalizeUsed(-1L, new BigDecimal("100.00"), 500));
        assertTrue(e.getMessage().contains("游客"));
        assertEquals(0L, service.normalizeUsed(-1L, new BigDecimal("100.00"), 0));
    }

    @Test
    void maxPointsKeepsPayAtLeastOneCent() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(99999, 0, 0));
        assertEquals(0L, service.maxPoints(MEMBER_ID, new BigDecimal("0.01")));
        assertEquals(0L, service.maxPoints(MEMBER_ID, new BigDecimal("0.009")));
        assertEquals(900L, service.maxPoints(MEMBER_ID, new BigDecimal("10.00")));
    }

    @Test
    void amountOfConvertsPointsByRate() {
        assertEquals(new BigDecimal("5.00"), service.amountOf(500));
        assertEquals(new BigDecimal("0.00"), service.amountOf(0));
    }

    @Test
    void freezeFailsWhenConditionUpdateMisses() {
        when(accountMapper.freeze(MEMBER_ID, 500)).thenReturn(0);
        BizException e = assertThrows(BizException.class, () -> service.freeze(MEMBER_ID, 500));
        assertTrue(e.getMessage().contains("积分可用额度不足"));
        verify(accountMapper).insertIgnore(MEMBER_ID);
    }

    @Test
    void freezeSkipsZeroPoints() {
        service.freeze(MEMBER_ID, 0);
        verify(accountMapper, never()).freeze(anyLong(), anyLong());
        verify(accountMapper, never()).insertIgnore(anyLong());
    }

    @Test
    void settleDeductsUsedAndEarnsByLevelRate() {
        when(memberLevelService.rateOf(100)).thenReturn(new BigDecimal("1.50"));
        when(accountMapper.settleDeduct(MEMBER_ID, 500)).thenReturn(1);
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(1000, 500, 100));
        // 实付 300 − 运费 20 = 280 → 成长 280，积分 floor(280 × 1.5) = 420
        service.settle(paidOrder(500, 0, "300.00", "20.00"));

        verify(accountMapper).settleDeduct(MEMBER_ID, 500);
        verify(accountMapper).earn(MEMBER_ID, 420, 280);
        verify(logMapper, times(2)).insert(any(PointLog.class));
        verify(logMapper).insert(argThat((PointLog log) -> log.getType() == PointLog.TYPE_USE
                && log.getPoints() == -500));
        verify(logMapper).insert(argThat((PointLog log) -> log.getType() == PointLog.TYPE_EARN
                && log.getPoints() == 420 && log.getOrderNo().equals("YC20260101001")));
        verify(orderMapper).markEarnedPoints(100L, 420);
    }

    @Test
    void settleSkipsGuestsAndDisabledSwitch() {
        Order guest = paidOrder(0, 0, "100.00", "0.00");
        guest.setUserId(-3L);
        service.settle(guest);
        verify(accountMapper, never()).insertIgnore(anyLong());

        PointService disabled = new PointService(accountMapper, logMapper, orderMapper,
                memberLevelService, RATE, false);
        disabled.settle(paidOrder(0, 0, "100.00", "0.00"));
        verify(memberLevelService, never()).rateOf(anyLong());
    }

    @Test
    void settleSwallowsAccountFailure() {
        when(accountMapper.settleDeduct(MEMBER_ID, 500)).thenThrow(new IllegalStateException("db down"));
        // 钱已经收了：积分异常只告警，不向上抛
        service.settle(paidOrder(500, 0, "300.00", "0.00"));
        verify(orderMapper, never()).markEarnedPoints(anyLong(), anyInt());
    }

    @Test
    void fullRefundClawsBackEarnedThenReturnsUsed() {
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(300, 0, 280));
        service.onFullRefund(paidOrder(500, 420, "300.00", "20.00"));

        verify(accountMapper).clawback(MEMBER_ID, 420, 420);
        verify(accountMapper).refundBack(MEMBER_ID, 500);
        verify(logMapper).insert(argThat((PointLog log) -> log.getType() == PointLog.TYPE_CLAWBACK
                && log.getPoints() == -420));
        verify(logMapper).insert(argThat((PointLog log) -> log.getType() == PointLog.TYPE_RETURN
                && log.getPoints() == 500));
    }

    @Test
    void fullRefundWithoutPointsDoesNothing() {
        service.onFullRefund(paidOrder(0, 0, "300.00", "20.00"));
        verify(accountMapper, never()).clawback(anyLong(), anyLong(), anyLong());
        verify(accountMapper, never()).refundBack(anyLong(), anyLong());
        verify(logMapper, never()).insert(any(PointLog.class));
    }

    @Test
    void logsPaginateWithTypeFilter() {
        PointLog item = new PointLog();
        item.setId(1L);
        item.setType(PointLog.TYPE_EARN);
        item.setPoints(120L);
        item.setBalanceAfter(120L);
        Page<PointLog> page = new Page<>(1, 20);
        page.setRecords(List.of(item));
        page.setTotal(1);
        when(logMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<Map<String, Object>> result = service.logs(MEMBER_ID, 1, 20, PointLog.TYPE_EARN);

        assertEquals(1, result.getTotal());
        assertEquals("消费获得", result.getRecords().get(0).get("typeText"));
        assertEquals(120L, result.getRecords().get(0).get("points"));
    }

    @Test
    void logsRejectGuest() {
        assertThrows(BizException.class, () -> service.logs(-1L, 1, 20, null));
    }

    @Test
    void consumeDeductsAndWritesExchangeLog() {
        when(accountMapper.consume(MEMBER_ID, 500)).thenReturn(1);
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(800, 0, 100));

        long balance = service.consume(MEMBER_ID, 500, "兑换「5 元无门槛券」");

        assertEquals(800L, balance);
        verify(accountMapper).consume(MEMBER_ID, 500);
        ArgumentCaptor<PointLog> captor = ArgumentCaptor.forClass(PointLog.class);
        verify(logMapper).insert(captor.capture());
        assertEquals(PointLog.TYPE_EXCHANGE, captor.getValue().getType());
        assertEquals(-500L, captor.getValue().getPoints());
    }

    @Test
    void consumeRejectsWhenFreezeEatsAvailable() {
        when(accountMapper.consume(MEMBER_ID, 500)).thenReturn(0);
        when(accountMapper.selectByMember(MEMBER_ID)).thenReturn(account(800, 600, 100));

        BizException e = assertThrows(BizException.class, () -> service.consume(MEMBER_ID, 500, "兑换"));
        assertEquals("积分不足，还差 300 分", e.getMessage());
        verify(logMapper, never()).insert(any(PointLog.class));
    }

    @Test
    void consumeRejectsWhenPointsDisabled() {
        PointService disabled = new PointService(accountMapper, logMapper, orderMapper, memberLevelService, RATE, false);
        BizException e = assertThrows(BizException.class, () -> disabled.consume(MEMBER_ID, 500, "兑换"));
        assertEquals("积分功能未开启", e.getMessage());
        verify(accountMapper, never()).consume(anyLong(), anyLong());
    }
}
