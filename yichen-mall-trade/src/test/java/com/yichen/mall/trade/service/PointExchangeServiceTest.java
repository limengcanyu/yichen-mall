package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.PointExchangeRequest;
import com.yichen.mall.trade.entity.Coupon;
import com.yichen.mall.trade.entity.PointExchange;
import com.yichen.mall.trade.entity.UserCoupon;
import com.yichen.mall.trade.mapper.CouponMapper;
import com.yichen.mall.trade.mapper.PointExchangeMapper;
import com.yichen.mall.trade.mapper.UserCouponMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 积分兑换优惠券单测（M35）：钉住「只出启用且在期、先发券后扣分、失败不动积分、不允许换券」四条口径。
 *
 * <p>唯一键与库存自增的真实并发行为由 e2e 兜底，这里只钉服务层的校验与调用顺序。
 */
class PointExchangeServiceTest {

    private static final long USER = 7L;
    private static final long COUPON_ID = 11L;

    private PointExchangeMapper exchangeMapper;
    private CouponMapper couponMapper;
    private UserCouponMapper userCouponMapper;
    private CouponService couponService;
    private PointService pointService;
    private PointExchangeService service;

    private final LocalDateTime now = LocalDateTime.now();

    @BeforeEach
    void setUp() {
        exchangeMapper = mock(PointExchangeMapper.class);
        couponMapper = mock(CouponMapper.class);
        userCouponMapper = mock(UserCouponMapper.class);
        couponService = mock(CouponService.class);
        pointService = mock(PointService.class);
        service = new PointExchangeService(exchangeMapper, couponMapper, userCouponMapper, couponService, pointService);
        // 券视图由 CouponService 给出，mock 里只回最小集合，避免 row() 拿到 null
        when(couponService.viewOf(any(Coupon.class))).thenAnswer(invocation -> {
            Coupon coupon = invocation.getArgument(0);
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", coupon.getName());
            map.put("faceText", "¥5");
            map.put("ruleText", "无门槛");
            return map;
        });
    }

    private Coupon coupon(int status, LocalDateTime start, LocalDateTime end, int total, int issued) {
        Coupon coupon = new Coupon();
        coupon.setId(COUPON_ID);
        coupon.setName("5 元无门槛券");
        coupon.setType(Coupon.TYPE_AMOUNT);
        coupon.setThresholdAmount(BigDecimal.ZERO);
        coupon.setDiscountAmount(new BigDecimal("5.00"));
        coupon.setStatus(status);
        coupon.setStartTime(start);
        coupon.setEndTime(end);
        coupon.setTotalCount(total);
        coupon.setIssuedCount(issued);
        return coupon;
    }

    private Coupon liveCoupon() {
        return coupon(Coupon.STATUS_ENABLED, now.minusDays(1), now.plusDays(7), 100, 0);
    }

    private PointExchange config(Long id, int points, int enabled) {
        PointExchange config = new PointExchange();
        config.setId(id);
        config.setCouponId(COUPON_ID);
        config.setPoints(points);
        config.setSortNo(10);
        config.setEnabled(enabled);
        return config;
    }

    private PointExchangeRequest request(Long couponId, Integer points, Integer sortNo, Integer enabled) {
        PointExchangeRequest request = new PointExchangeRequest();
        request.setCouponId(couponId);
        request.setPoints(points);
        request.setSortNo(sortNo);
        request.setEnabled(enabled);
        return request;
    }

    // ---------- 买家列表 ----------

    @Test
    void mallListReturnsEmptyWithoutConfig() {
        when(exchangeMapper.selectList(any())).thenReturn(List.of());
        assertTrue(service.mallList(USER).isEmpty());
    }

    @Test
    void mallListSkipsInvalidCoupons() {
        PointExchange live = config(1L, 500, 1);
        PointExchange expired = config(2L, 500, 1);
        expired.setCouponId(12L);
        when(exchangeMapper.selectList(any())).thenReturn(List.of(live, expired));
        Coupon ok = liveCoupon();
        Coupon dead = coupon(Coupon.STATUS_ENABLED, now.minusDays(9), now.minusDays(1), 100, 0);
        dead.setId(12L);
        when(couponMapper.selectBatchIds(any())).thenReturn(List.of(ok, dead));

        List<Map<String, Object>> list = service.mallList(null);

        assertEquals(1, list.size());
        assertEquals(1L, list.get(0).get("id"));
    }

    @Test
    void mallListMarksOwnedAndSoldOut() {
        when(exchangeMapper.selectList(any())).thenReturn(List.of(config(1L, 500, 1)));
        when(couponMapper.selectBatchIds(any()))
                .thenReturn(List.of(coupon(Coupon.STATUS_ENABLED, now.minusDays(1), now.plusDays(7), 100, 100)));
        UserCoupon owned = new UserCoupon();
        owned.setCouponId(COUPON_ID);
        when(userCouponMapper.selectList(any())).thenReturn(List.of(owned));

        Map<String, Object> row = service.mallList(USER).get(0);

        assertEquals(true, row.get("owned"));
        assertEquals(true, row.get("soldOut"));
        assertEquals(500, row.get("points"));
    }

    @Test
    void mallListGuestSkipsOwnedLookup() {
        when(exchangeMapper.selectList(any())).thenReturn(List.of(config(1L, 500, 1)));
        when(couponMapper.selectBatchIds(any())).thenReturn(List.of(liveCoupon()));

        Map<String, Object> row = service.mallList(null).get(0);

        assertEquals(false, row.get("owned"));
        assertEquals(false, row.get("soldOut"));
        verify(userCouponMapper, never()).selectList(any());
    }

    // ---------- 兑换 ----------

    @Test
    void exchangeIssuesCouponThenConsumesPoints() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 1));
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        Map<String, Object> issued = new LinkedHashMap<>();
        issued.put("userCouponId", 88L);
        issued.put("faceText", "¥5");
        issued.put("ruleText", "无门槛");
        issued.put("expireAt", now.plusDays(7));
        when(couponService.issue(USER, COUPON_ID, UserCoupon.SOURCE_EXCHANGE, 500)).thenReturn(issued);
        when(pointService.consume(eq(USER), eq(500), any())).thenReturn(300L);

        Map<String, Object> result = service.exchange(USER, 1L);

        assertEquals(500, result.get("points"));
        assertEquals(300L, result.get("balance"));
        assertEquals(88L, result.get("userCouponId"));
        assertEquals("5 元无门槛券", result.get("couponName"));
        InOrder order = inOrder(couponService, pointService);
        order.verify(couponService).issue(USER, COUPON_ID, UserCoupon.SOURCE_EXCHANGE, 500);
        order.verify(pointService).consume(eq(USER), eq(500), any());
    }

    @Test
    void exchangeRejectsMissingConfig() {
        when(exchangeMapper.selectById(9L)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.exchange(USER, 9L));
        assertEquals("兑换活动不存在", e.getMessage());
    }

    @Test
    void exchangeRejectsDisabledConfig() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 0));
        BizException e = assertThrows(BizException.class, () -> service.exchange(USER, 1L));
        assertEquals("兑换活动已关闭", e.getMessage());
        verify(couponService, never()).issue(anyLong(), anyLong(), anyInt(), anyInt());
    }

    @Test
    void exchangeRejectsMissingCoupon() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 1));
        when(couponMapper.selectById(COUPON_ID)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.exchange(USER, 1L));
        assertEquals("优惠券不存在", e.getMessage());
    }

    @Test
    void exchangeDoesNotConsumeWhenIssueFails() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 1));
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        when(couponService.issue(USER, COUPON_ID, UserCoupon.SOURCE_EXCHANGE, 500))
                .thenThrow(new BizException("该优惠券已领取"));

        BizException e = assertThrows(BizException.class, () -> service.exchange(USER, 1L));

        assertEquals("该优惠券已领取", e.getMessage());
        verify(pointService, never()).consume(anyLong(), anyInt(), any());
    }

    @Test
    void exchangePropagatesConsumeFailure() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 1));
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        when(couponService.issue(USER, COUPON_ID, UserCoupon.SOURCE_EXCHANGE, 500)).thenReturn(new LinkedHashMap<>());
        when(pointService.consume(eq(USER), eq(500), any()))
                .thenThrow(new BizException("积分不足，还差 200 分"));

        BizException e = assertThrows(BizException.class, () -> service.exchange(USER, 1L));
        assertEquals("积分不足，还差 200 分", e.getMessage());
    }

    // ---------- 管理端 ----------

    @Test
    void adminCreateRejectsMissingCouponId() {
        BizException e = assertThrows(BizException.class, () -> service.adminCreate(request(null, 500, 10, 1)));
        assertEquals("请选择要兑换的优惠券", e.getMessage());
    }

    @Test
    void adminCreateRejectsUnknownCoupon() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.adminCreate(request(COUPON_ID, 500, 10, 1)));
        assertEquals("优惠券不存在", e.getMessage());
    }

    @Test
    void adminCreateRejectsDuplicateConfig() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        when(exchangeMapper.selectCount(any())).thenReturn(1L);
        BizException e = assertThrows(BizException.class, () -> service.adminCreate(request(COUPON_ID, 500, 10, 1)));
        assertEquals("该券已配置兑换", e.getMessage());
        verify(exchangeMapper, never()).insert(any(PointExchange.class));
    }

    @Test
    void adminCreateRejectsPointsOutOfRange() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        when(exchangeMapper.selectCount(any())).thenReturn(0L);
        assertThrows(BizException.class, () -> service.adminCreate(request(COUPON_ID, 0, 10, 1)));
        assertThrows(BizException.class, () -> service.adminCreate(request(COUPON_ID, 100001, 10, 1)));
        assertThrows(BizException.class, () -> service.adminCreate(request(COUPON_ID, null, 10, 1)));
        verify(exchangeMapper, never()).insert(any(PointExchange.class));
    }

    @Test
    void adminCreateDefaultsSortAndEnabled() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        when(exchangeMapper.selectCount(any())).thenReturn(0L);

        service.adminCreate(request(COUPON_ID, 500, null, null));

        ArgumentCaptor<PointExchange> captor = ArgumentCaptor.forClass(PointExchange.class);
        verify(exchangeMapper).insert(captor.capture());
        assertEquals(COUPON_ID, captor.getValue().getCouponId());
        assertEquals(500, captor.getValue().getPoints());
        assertEquals(10, captor.getValue().getSortNo());
        assertEquals(PointExchange.STATUS_ENABLED, captor.getValue().getEnabled());
    }

    @Test
    void adminCreateRejectsSortOutOfRange() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());
        when(exchangeMapper.selectCount(any())).thenReturn(0L);
        BizException e = assertThrows(BizException.class,
                () -> service.adminCreate(request(COUPON_ID, 500, 10000, 1)));
        assertEquals("排序需在 0–9999 之间", e.getMessage());
    }

    @Test
    void adminUpdateRejectsCouponSwitch() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 1));
        BizException e = assertThrows(BizException.class,
                () -> service.adminUpdate(1L, request(99L, 600, null, null)));
        assertEquals("不支持更换优惠券，请删除后重新创建", e.getMessage());
    }

    @Test
    void adminUpdateRejectsMissingConfig() {
        when(exchangeMapper.selectById(3L)).thenReturn(null);
        BizException e = assertThrows(BizException.class,
                () -> service.adminUpdate(3L, request(null, 600, null, null)));
        assertEquals("兑换活动不存在", e.getMessage());
    }

    @Test
    void adminUpdateAppliesPointsSortAndEnabled() {
        PointExchange existing = config(1L, 500, 1);
        when(exchangeMapper.selectById(1L)).thenReturn(existing);
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());

        service.adminUpdate(1L, request(null, 1200, 30, 0));

        assertEquals(1200, existing.getPoints());
        assertEquals(30, existing.getSortNo());
        assertEquals(0, existing.getEnabled());
        verify(exchangeMapper).updateById(existing);
    }

    @Test
    void adminStatusRejectsInvalidValue() {
        when(exchangeMapper.selectById(1L)).thenReturn(config(1L, 500, 1));
        BizException e = assertThrows(BizException.class, () -> service.adminStatus(1L, 2));
        assertEquals("启用状态只能是 0 或 1", e.getMessage());
        assertThrows(BizException.class, () -> service.adminStatus(1L, null));
    }

    @Test
    void adminStatusToggles() {
        PointExchange existing = config(1L, 500, 1);
        when(exchangeMapper.selectById(1L)).thenReturn(existing);
        when(couponMapper.selectById(COUPON_ID)).thenReturn(liveCoupon());

        Map<String, Object> row = service.adminStatus(1L, 0);

        assertEquals(0, existing.getEnabled());
        assertEquals(0, row.get("enabled"));
        verify(exchangeMapper).updateById(existing);
    }

    @Test
    void adminListMarksInvalidCoupon() {
        when(exchangeMapper.selectList(any())).thenReturn(List.of(config(1L, 500, 1)));
        when(couponMapper.selectBatchIds(any()))
                .thenReturn(List.of(coupon(Coupon.STATUS_DISABLED, now.minusDays(1), now.plusDays(7), 100, 0)));

        Map<String, Object> row = service.adminList().get(0);

        assertEquals(true, row.get("couponInvalid"));
    }
}
