package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.CouponCreateRequest;
import com.yichen.mall.trade.entity.Coupon;
import com.yichen.mall.trade.entity.UserCoupon;
import com.yichen.mall.trade.mapper.CouponMapper;
import com.yichen.mall.trade.mapper.UserCouponMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CouponService 单测（M22）：券面额算法、领取前置校验、下单锁券与退券。
 */
class CouponServiceTest {

    private static final Long USER_ID = 7L;
    private static final Long COUPON_ID = 30L;
    private static final Long USER_COUPON_ID = 300L;

    private CouponMapper couponMapper;
    private UserCouponMapper userCouponMapper;
    private CouponService service;

    @BeforeEach
    void setUp() {
        couponMapper = mock(CouponMapper.class);
        userCouponMapper = mock(UserCouponMapper.class);
        service = new CouponService(couponMapper, userCouponMapper);
    }

    // ---------- 面额计算 ----------

    @Test
    void amountCouponSubtractsFixedAmount() {
        Coupon coupon = amountCoupon("500.00", "50.00");

        assertEquals(new BigDecimal("50.00"), service.discountOf(coupon, new BigDecimal("3999.00")));
    }

    @Test
    void amountCouponRejectsTotalBelowThreshold() {
        Coupon coupon = amountCoupon("500.00", "50.00");

        BizException e = assertThrows(BizException.class,
                () -> service.discountOf(coupon, new BigDecimal("499.99")));
        assertTrue(e.getMessage().contains("满"));
    }

    @Test
    void rateCouponAppliesRateAndRoundsToCent() {
        Coupon coupon = rateCoupon("0.85", null);

        // 3999 × 0.85 = 3399.15，减 599.85
        assertEquals(new BigDecimal("599.85"), service.discountOf(coupon, new BigDecimal("3999.00")));
    }

    @Test
    void rateCouponHonoursCap() {
        Coupon coupon = rateCoupon("0.50", "100.00");

        assertEquals(new BigDecimal("100.00"), service.discountOf(coupon, new BigDecimal("3999.00")));
    }

    @Test
    void discountNeverDrivesPayAmountBelowOneCent() {
        Coupon coupon = amountCoupon("0.00", "50.00");

        // 总额 10 元、券面 50 元：最多减到实付 0.01
        assertEquals(new BigDecimal("9.99"), service.discountOf(coupon, new BigDecimal("10.00")));
    }

    @Test
    void discountCapSubtractsPromotionAmount() {
        Coupon coupon = amountCoupon("0.00", "50.00");

        // M30：活动先减 30，券只能把剩下的 20 减到实付 0.01，即最多 19.99
        assertEquals(new BigDecimal("19.99"),
                service.discountOf(coupon, new BigDecimal("50.00"), new BigDecimal("30.00")));
    }

    @Test
    void discountCapWithoutPromotionKeepsOldBehaviour() {
        Coupon coupon = amountCoupon("0.00", "50.00");

        assertEquals(new BigDecimal("9.99"),
                service.discountOf(coupon, new BigDecimal("10.00"), BigDecimal.ZERO));
    }

    // ---------- 领取 ----------

    @Test
    void claimInsertsUserCouponWithCouponEndTime() {
        Coupon coupon = enabledCoupon();
        when(couponMapper.selectById(COUPON_ID)).thenReturn(coupon);
        when(userCouponMapper.selectCount(any())).thenReturn(0L);
        when(couponMapper.claimStock(COUPON_ID, 0L)).thenReturn(1);
        when(userCouponMapper.insert(any(UserCoupon.class))).thenAnswer(inv -> {
            UserCoupon saved = inv.getArgument(0);
            saved.setId(USER_COUPON_ID);
            return 1;
        });

        Map<String, Object> result = service.claim(USER_ID, COUPON_ID);

        assertEquals(USER_COUPON_ID, result.get("userCouponId"));
        assertEquals(coupon.getEndTime(), result.get("expireAt"));
        verify(userCouponMapper).insert(any(UserCoupon.class));
    }

    @Test
    void claimTwiceIsRejected() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(enabledCoupon());
        when(userCouponMapper.selectCount(any())).thenReturn(1L);

        BizException e = assertThrows(BizException.class, () -> service.claim(USER_ID, COUPON_ID));
        assertTrue(e.getMessage().contains("已领取"));
        verify(couponMapper, never()).claimStock(anyLong(), anyLong());
    }

    @Test
    void claimSoldOutIsRejected() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(enabledCoupon());
        when(userCouponMapper.selectCount(any())).thenReturn(0L);
        when(couponMapper.claimStock(COUPON_ID, 0L)).thenReturn(0);

        BizException e = assertThrows(BizException.class, () -> service.claim(USER_ID, COUPON_ID));
        assertTrue(e.getMessage().contains("领完"));
    }

    @Test
    void claimBeforeStartIsRejected() {
        Coupon coupon = enabledCoupon();
        coupon.setStartTime(LocalDateTime.now().plusDays(1));
        when(couponMapper.selectById(COUPON_ID)).thenReturn(coupon);

        BizException e = assertThrows(BizException.class, () -> service.claim(USER_ID, COUPON_ID));
        assertTrue(e.getMessage().contains("尚未开始"));
    }

    @Test
    void duplicateKeyWhileClaimingIsFriendlyError() {
        when(couponMapper.selectById(COUPON_ID)).thenReturn(enabledCoupon());
        when(userCouponMapper.selectCount(any())).thenReturn(0L);
        when(couponMapper.claimStock(COUPON_ID, 0L)).thenReturn(1);
        when(userCouponMapper.insert(any(UserCoupon.class))).thenThrow(new DuplicateKeyException("uk"));

        BizException e = assertThrows(BizException.class, () -> service.claim(USER_ID, COUPON_ID));
        assertTrue(e.getMessage().contains("已领取"));
    }

    // ---------- 下单锁券 / 退券 ----------

    @Test
    void prepareReturnsDiscountForOwnedUnusedCoupon() {
        when(userCouponMapper.selectById(USER_COUPON_ID)).thenReturn(userCoupon(UserCoupon.STATUS_UNUSED));
        when(couponMapper.selectById(COUPON_ID)).thenReturn(enabledCoupon());

        CouponService.CouponUse use = service.prepare(USER_ID, USER_COUPON_ID, new BigDecimal("3999.00"));

        assertEquals(COUPON_ID, use.couponId());
        assertEquals(USER_COUPON_ID, use.userCouponId());
        assertEquals(new BigDecimal("50.00"), use.discount());
    }

    @Test
    void prepareRejectsCouponOfAnotherUser() {
        UserCoupon other = userCoupon(UserCoupon.STATUS_UNUSED);
        other.setUserId(USER_ID + 1);
        when(userCouponMapper.selectById(USER_COUPON_ID)).thenReturn(other);

        assertThrows(BizException.class,
                () -> service.prepare(USER_ID, USER_COUPON_ID, new BigDecimal("3999.00")));
    }

    @Test
    void prepareRejectsUsedCoupon() {
        when(userCouponMapper.selectById(USER_COUPON_ID)).thenReturn(userCoupon(UserCoupon.STATUS_USED));

        BizException e = assertThrows(BizException.class,
                () -> service.prepare(USER_ID, USER_COUPON_ID, new BigDecimal("3999.00")));
        assertTrue(e.getMessage().contains("已被使用"));
    }

    @Test
    void prepareRejectsExpiredCoupon() {
        UserCoupon expired = userCoupon(UserCoupon.STATUS_UNUSED);
        expired.setExpireAt(LocalDateTime.now().minusMinutes(1));
        when(userCouponMapper.selectById(USER_COUPON_ID)).thenReturn(expired);

        BizException e = assertThrows(BizException.class,
                () -> service.prepare(USER_ID, USER_COUPON_ID, new BigDecimal("3999.00")));
        assertTrue(e.getMessage().contains("已过期"));
    }

    @Test
    void lockToOrderFailsWhenConditionUpdateMisses() {
        when(userCouponMapper.lockForOrder(eq(USER_COUPON_ID), eq(USER_ID), eq(100L), any()))
                .thenReturn(0);

        BizException e = assertThrows(BizException.class,
                () -> service.lockToOrder(USER_ID, USER_COUPON_ID, 100L));
        assertTrue(e.getMessage().contains("已被使用"));
    }

    @Test
    void releaseByOrderReleasesEveryUsedCouponOfOrder() {
        UserCoupon first = userCoupon(UserCoupon.STATUS_USED);
        UserCoupon second = userCoupon(UserCoupon.STATUS_USED);
        second.setId(USER_COUPON_ID + 1);
        when(userCouponMapper.selectList(any())).thenReturn(List.of(first, second));

        service.releaseByOrder(100L);

        verify(userCouponMapper).release(eq(USER_COUPON_ID), any());
        verify(userCouponMapper).release(eq(USER_COUPON_ID + 1), any());
    }

    // ---------- 管理端校验 ----------

    @Test
    void createRejectsAmountAboveThreshold() {
        CouponCreateRequest request = createRequest();
        request.setThresholdAmount(new BigDecimal("100.00"));
        request.setDiscountAmount(new BigDecimal("200.00"));

        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("不能高于使用门槛"));
    }

    @Test
    void createRejectsRateOfOne() {
        CouponCreateRequest request = createRequest();
        request.setType(Coupon.TYPE_RATE);
        request.setDiscountAmount(null);
        request.setDiscountRate(BigDecimal.ONE);

        assertThrows(BizException.class, () -> service.create(request));
    }

    @Test
    void createRejectsBadTimeRange() {
        CouponCreateRequest request = createRequest();
        request.setEndTime(request.getStartTime());

        BizException e = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(e.getMessage().contains("结束时间"));
    }

    // ---------- 夹具 ----------

    private Coupon amountCoupon(String threshold, String amount) {
        Coupon coupon = new Coupon();
        coupon.setType(Coupon.TYPE_AMOUNT);
        coupon.setThresholdAmount(new BigDecimal(threshold));
        coupon.setDiscountAmount(new BigDecimal(amount));
        return coupon;
    }

    private Coupon rateCoupon(String rate, String cap) {
        Coupon coupon = new Coupon();
        coupon.setType(Coupon.TYPE_RATE);
        coupon.setThresholdAmount(BigDecimal.ZERO);
        coupon.setDiscountRate(new BigDecimal(rate));
        coupon.setDiscountCap(cap == null ? null : new BigDecimal(cap));
        return coupon;
    }

    private Coupon enabledCoupon() {
        Coupon coupon = new Coupon();
        coupon.setId(COUPON_ID);
        coupon.setName("双十二满减券");
        coupon.setType(Coupon.TYPE_AMOUNT);
        coupon.setThresholdAmount(new BigDecimal("500.00"));
        coupon.setDiscountAmount(new BigDecimal("50.00"));
        coupon.setTotalCount(1000);
        coupon.setIssuedCount(10);
        coupon.setStartTime(LocalDateTime.now().minusDays(1));
        coupon.setEndTime(LocalDateTime.now().plusDays(30));
        coupon.setStatus(Coupon.STATUS_ENABLED);
        return coupon;
    }

    private UserCoupon userCoupon(int status) {
        UserCoupon userCoupon = new UserCoupon();
        userCoupon.setId(USER_COUPON_ID);
        userCoupon.setCouponId(COUPON_ID);
        userCoupon.setUserId(USER_ID);
        userCoupon.setStatus(status);
        userCoupon.setExpireAt(LocalDateTime.now().plusDays(30));
        return userCoupon;
    }

    private CouponCreateRequest createRequest() {
        CouponCreateRequest request = new CouponCreateRequest();
        request.setName("双十二满减券");
        request.setType(Coupon.TYPE_AMOUNT);
        request.setThresholdAmount(new BigDecimal("500.00"));
        request.setDiscountAmount(new BigDecimal("50.00"));
        request.setTotalCount(1000);
        request.setStartTime(LocalDateTime.now());
        request.setEndTime(LocalDateTime.now().plusDays(10));
        return request;
    }
}
