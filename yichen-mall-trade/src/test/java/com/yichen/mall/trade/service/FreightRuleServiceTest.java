package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.FreightRuleRequest;
import com.yichen.mall.trade.entity.FreightRule;
import com.yichen.mall.trade.mapper.FreightRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 运费规则单测（M29）：只锁两条不变量——运费按「商品额」判定，以及「没有规则就免运费」。
 *
 * <p>金额口径一旦漂移，前端展示、下单实付、售后可退额会同时错位，所以边界值（等于门槛、
 * 门槛为 0、基础运费为 0）都单独覆盖。
 */
class FreightRuleServiceTest {

    private FreightRuleMapper freightRuleMapper;
    private FreightRuleService service;

    @BeforeEach
    void setUp() {
        freightRuleMapper = mock(FreightRuleMapper.class);
        service = new FreightRuleService(freightRuleMapper);
    }

    private FreightRule rule(String threshold, String baseFee) {
        FreightRule rule = new FreightRule();
        rule.setId(1L);
        rule.setTenantId(0L);
        rule.setName("默认运费");
        rule.setFreeThreshold(new BigDecimal(threshold));
        rule.setBaseFee(new BigDecimal(baseFee));
        rule.setSortNo(10);
        rule.setEnabled(1);
        return rule;
    }

    private FreightRuleRequest request(String threshold, String baseFee, Integer enabled) {
        FreightRuleRequest request = new FreightRuleRequest();
        request.setName("默认运费");
        request.setFreeThreshold(new BigDecimal(threshold));
        request.setBaseFee(new BigDecimal(baseFee));
        request.setEnabled(enabled);
        request.setSortNo(10);
        return request;
    }

    @Test
    void chargesBaseFeeBelowThreshold() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("99.00", "8.00"));

        assertEquals(new BigDecimal("8.00"), service.freightOf(new BigDecimal("39.80")));
    }

    @Test
    void freeShippingWhenTotalReachesThreshold() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("99.00", "8.00"));

        // 等于门槛也算包邮：文案说「满 99 包邮」，判定必须同口径
        assertEquals(new BigDecimal("0.00"), service.freightOf(new BigDecimal("99.00")));
        assertEquals(new BigDecimal("0.00"), service.freightOf(new BigDecimal("120.00")));
    }

    @Test
    void zeroThresholdMeansPermanentFreeShipping() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("0.00", "8.00"));

        // 门槛 0 是「永久包邮」语义，不是「所有订单都不达标」，所以基础运费不生效
        assertEquals(new BigDecimal("0.00"), service.freightOf(new BigDecimal("0.01")));
    }

    @Test
    void zeroBaseFeeMeansFreeShippingEvenBelowThreshold() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("99.00", "0.00"));

        assertEquals(new BigDecimal("0.00"), service.freightOf(new BigDecimal("10.00")));
    }

    @Test
    void noRuleMeansFreeShipping() {
        when(freightRuleMapper.selectOne(any())).thenReturn(null);

        assertEquals(new BigDecimal("0.00"), service.freightOf(new BigDecimal("10.00")));
        Map<String, Object> view = service.described(new BigDecimal("10.00"));
        assertEquals(true, view.get("freeShipping"));
        assertEquals("全店免运费", view.get("freightText"));
        assertNull(view.get("name"));
    }

    @Test
    void describedTextSwitchesBetweenFreeAndCharge() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("99.00", "8.00"));

        Map<String, Object> below = service.described(new BigDecimal("39.80"));
        assertEquals("满 99 元包邮，未满收 8 元运费", below.get("freightText"));
        assertEquals(false, below.get("freeShipping"));
        assertEquals(new BigDecimal("8.00"), below.get("freightAmount"));

        Map<String, Object> reached = service.described(new BigDecimal("99.00"));
        assertEquals("已满 99 元包邮", reached.get("freightText"));
        assertEquals(true, reached.get("freeShipping"));
    }

    @Test
    void saveCreatesRuleWhenNoneExists() {
        when(freightRuleMapper.selectOne(any())).thenReturn(null, rule("99.00", "8.00"));

        Map<String, Object> saved = service.adminSave(request("99.00", "8.00", 1));

        verify(freightRuleMapper).insert(any(FreightRule.class));
        assertEquals("默认运费", saved.get("name"));
        assertEquals(new BigDecimal("8.00"), saved.get("baseFee"));
        assertEquals(false, saved.get("permanentFree"));
    }

    @Test
    void saveUpdatesExistingAndZeroesBaseFeeWhenPermanentFree() {
        FreightRule existing = rule("99.00", "8.00");
        when(freightRuleMapper.selectOne(any())).thenReturn(existing);

        Map<String, Object> saved = service.adminSave(request("0", "8.00", 1));

        // 永久包邮下基础运费不生效，保存时直接归零，避免界面出现自相矛盾的配置
        assertEquals(new BigDecimal("0.00"), existing.getBaseFee());
        assertEquals(new BigDecimal("0.00"), existing.getFreeThreshold());
        assertTrue(Boolean.TRUE.equals(saved.get("permanentFree")));
        verify(freightRuleMapper).updateById(existing);
        verify(freightRuleMapper, never()).insert(any(FreightRule.class));
    }

    @Test
    void adminDetailTreatsZeroBaseFeeAsPermanentFree() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("99.00", "0.00"));

        Map<String, Object> detail = service.adminDetail();

        // 基础运费为 0 时任一笔都免运费，标记必须与「全店免运费」文案一致
        assertTrue(Boolean.TRUE.equals(detail.get("permanentFree")));
        assertEquals("全店免运费", detail.get("previewText"));
    }

    @Test
    void saveRejectsUnknownEnabledValue() {
        when(freightRuleMapper.selectOne(any())).thenReturn(rule("99.00", "8.00"));

        assertThrows(BizException.class, () -> service.adminSave(request("99.00", "8.00", 2)));
        verify(freightRuleMapper, never()).updateById(any(FreightRule.class));
    }
}
