package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.PromotionRequest;
import com.yichen.mall.trade.entity.Promotion;
import com.yichen.mall.trade.entity.PromotionTier;
import com.yichen.mall.trade.mapper.PromotionMapper;
import com.yichen.mall.trade.mapper.PromotionTierMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 满减活动单测（M30）：锁住三条不变量——一单只命中一条活动、只取最高命中档、减免不超过商品额。
 *
 * <p>活动与券的叠加顺序（先活动后券、券额封顶扣活动）在 {@code OrderServiceTest} 与
 * {@code CouponServiceTest} 各自锁定，这里只测活动自身的命中与配置校验。
 */
class PromotionServiceTest {

    private PromotionMapper promotionMapper;
    private PromotionTierMapper tierMapper;
    private PromotionService service;

    @BeforeEach
    void setUp() {
        promotionMapper = mock(PromotionMapper.class);
        tierMapper = mock(PromotionTierMapper.class);
        service = new PromotionService(promotionMapper, tierMapper);
    }

    private Promotion promotion(long id, String name, int sortNo, int enabled) {
        Promotion promotion = new Promotion();
        promotion.setId(id);
        promotion.setTenantId(0L);
        promotion.setName(name);
        promotion.setStartTime(LocalDateTime.now().minusDays(1));
        promotion.setEndTime(LocalDateTime.now().plusDays(1));
        promotion.setEnabled(enabled);
        promotion.setSortNo(sortNo);
        return promotion;
    }

    private PromotionTier tier(long id, long promotionId, String threshold, String discount) {
        PromotionTier tier = new PromotionTier();
        tier.setId(id);
        tier.setTenantId(0L);
        tier.setPromotionId(promotionId);
        tier.setThresholdAmount(new BigDecimal(threshold));
        tier.setDiscountAmount(new BigDecimal(discount));
        tier.setSortNo((int) id);
        return tier;
    }

    @Test
    void hitReturnsNullWhenNoActivePromotion() {
        when(promotionMapper.selectList(any())).thenReturn(List.of());

        assertNull(service.hit(new BigDecimal("399.00")));
    }

    @Test
    void hitReturnsNullWhenBelowFirstTier() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(promotion(1L, "元旦满减", 10, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(1L, 1L, "200.00", "30.00"),
                tier(2L, 1L, "500.00", "80.00")));

        assertNull(service.hit(new BigDecimal("199.99")));
    }

    @Test
    void hitUsesHighestTierInsteadOfSumming() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(promotion(1L, "元旦满减", 10, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(1L, 1L, "200.00", "30.00"),
                tier(2L, 1L, "500.00", "80.00")));

        PromotionService.PromotionHit hit = service.hit(new BigDecimal("520.00"));

        // 满 500 只减 80，不是 30 + 80
        assertEquals(new BigDecimal("80.00"), hit.discount());
        assertEquals(new BigDecimal("500.00"), hit.tierThreshold());
        assertEquals("满 500 减 80", hit.text());
    }

    @Test
    void hitTreatsExactThresholdAsHit() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(promotion(1L, "元旦满减", 10, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(tier(1L, 1L, "200.00", "30.00")));

        // 文案说「满 200 减 30」，等于门槛必须命中
        assertEquals(new BigDecimal("30.00"), service.hit(new BigDecimal("200.00")).discount());
    }

    @Test
    void hitPicksLargestDiscountAcrossPromotions() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(
                promotion(1L, "小活动", 10, 1),
                promotion(2L, "大活动", 20, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(1L, 1L, "100.00", "20.00"),
                tier(2L, 2L, "300.00", "50.00")));

        PromotionService.PromotionHit hit = service.hit(new BigDecimal("350.00"));

        assertEquals(2L, hit.promotionId());
        assertEquals(new BigDecimal("50.00"), hit.discount());
    }

    @Test
    void hitKeepsFirstPromotionWhenDiscountTies() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(
                promotion(9L, "先排序", 10, 1),
                promotion(3L, "后排序", 20, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(1L, 9L, "100.00", "30.00"),
                tier(2L, 3L, "100.00", "30.00")));

        // 查询已按 sort_no, id 升序，金额相同保留先出现的那条
        assertEquals(9L, service.hit(new BigDecimal("100.00")).promotionId());
    }

    @Test
    void hitSkipsPromotionWithoutTiers() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(
                promotion(1L, "空活动", 10, 1),
                promotion(2L, "正常活动", 20, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(tier(2L, 2L, "100.00", "10.00")));

        assertEquals(2L, service.hit(new BigDecimal("120.00")).promotionId());
    }

    @Test
    void createRejectsDiscountNotLessThanThreshold() {
        PromotionRequest request = request("元旦满减", "200.00", "200.00");

        BizException ex = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(ex.getMessage().contains("减免额需小于门槛"));
    }

    @Test
    void createRejectsDuplicateThresholds() {
        PromotionRequest request = request("元旦满减", "200.00", "30.00");
        PromotionRequest.Tier second = new PromotionRequest.Tier();
        second.setThresholdAmount(new BigDecimal("200.00"));
        second.setDiscountAmount(new BigDecimal("40.00"));
        request.setTiers(List.of(request.getTiers().get(0), second));

        BizException ex = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(ex.getMessage().contains("门槛不能重复"));
    }

    @Test
    void createRejectsEndBeforeStart() {
        PromotionRequest request = request("元旦满减", "200.00", "30.00");
        request.setEndTime(LocalDateTime.now().plusDays(1));
        request.setStartTime(LocalDateTime.now().plusDays(2));

        BizException ex = assertThrows(BizException.class, () -> service.create(request));
        assertTrue(ex.getMessage().contains("结束时间必须晚于开始时间"));
    }

    @Test
    void createInsertsPromotionAndTiers() {
        PromotionRequest request = request("元旦满减", "200.00", "30.00");
        PromotionRequest.Tier second = new PromotionRequest.Tier();
        second.setThresholdAmount(new BigDecimal("500.00"));
        second.setDiscountAmount(new BigDecimal("80.00"));
        request.setTiers(List.of(request.getTiers().get(0), second));
        when(promotionMapper.insert(any(Promotion.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, Promotion.class).setId(7L);
            return 1;
        });

        Long id = service.create(request);

        assertEquals(7L, id);
        verify(tierMapper, times(2)).insert(any(PromotionTier.class));
    }

    @Test
    void mallListOnlyReturnsActivePromotionsWithPreviewText() {
        when(promotionMapper.selectList(any())).thenReturn(List.of(promotion(1L, "元旦满减", 10, 1)));
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(2L, 1L, "500.00", "80.00"),
                tier(1L, 1L, "200.00", "30.00")));

        List<Map<String, Object>> list = service.mallList();

        assertEquals(1, list.size());
        assertEquals("满 200 减 30 · 满 500 减 80", list.get(0).get("previewText"));
    }

    @Test
    void adminListReportsDisabledStateEvenIfWindowIsRunning() {
        Promotion disabled = promotion(1L, "已停用活动", 10, 0);
        when(promotionMapper.selectList(any())).thenReturn(List.of(disabled));
        when(tierMapper.selectList(any())).thenReturn(List.of(tier(1L, 1L, "200.00", "30.00")));

        List<Map<String, Object>> list = service.adminList(null, null);

        assertEquals(PromotionService.STATE_DISABLED, list.get(0).get("state"));
        assertEquals("已停用", list.get(0).get("stateText"));
    }

    private PromotionRequest request(String name, String threshold, String discount) {
        PromotionRequest request = new PromotionRequest();
        request.setName(name);
        request.setStartTime(LocalDateTime.now().minusHours(1));
        request.setEndTime(LocalDateTime.now().plusDays(7));
        request.setEnabled(1);
        PromotionRequest.Tier tier = new PromotionRequest.Tier();
        tier.setThresholdAmount(new BigDecimal(threshold));
        tier.setDiscountAmount(new BigDecimal(discount));
        request.setTiers(new java.util.ArrayList<>(List.of(tier)));
        return request;
    }
}
