package com.yichen.mall.trade.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.trade.dto.MemberLevelRequest;
import com.yichen.mall.trade.entity.MemberLevel;
import com.yichen.mall.trade.mapper.MemberLevelMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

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
 * 会员等级服务单测（M32）：锁定「等级只按成长值现算」与各条配置校验。
 *
 * <p>等级是唯一算法 {@code levelOf(growth)}，一旦写成「读会员表 level_id」，
 * 运营改门槛后历史会员等级就会全部失真，故这里把边界值都钉住。
 */
class MemberLevelServiceTest {

    private MemberLevelMapper levelMapper;
    private MemberLevelService service;

    @BeforeEach
    void setUp() {
        levelMapper = mock(MemberLevelMapper.class);
        service = new MemberLevelService(levelMapper);
    }

    private MemberLevel level(Long id, String code, long growthMin, String rate) {
        MemberLevel level = new MemberLevel();
        level.setId(id);
        level.setCode(code);
        level.setName(code + "会员");
        level.setGrowthMin(growthMin);
        level.setPointRate(new BigDecimal(rate));
        level.setSortNo(10);
        level.setEnabled(1);
        return level;
    }

    private List<MemberLevel> seeds() {
        return List.of(level(1L, "NORMAL", 0, "1.00"), level(2L, "SILVER", 1000, "1.20"),
                level(3L, "GOLD", 5000, "1.50"));
    }

    @Test
    void levelOfPicksHighestReachedTier() {
        when(levelMapper.selectList(any())).thenReturn(seeds());
        assertEquals("NORMAL", service.levelOf(0).getCode());
        assertEquals("NORMAL", service.levelOf(999).getCode());
        assertEquals("SILVER", service.levelOf(1000).getCode());
        assertEquals("GOLD", service.levelOf(5000).getCode());
        assertEquals("GOLD", service.levelOf(999999).getCode());
    }

    @Test
    void levelOfReturnsNullWhenNoTierReached() {
        when(levelMapper.selectList(any())).thenReturn(List.of(level(2L, "SILVER", 1000, "1.20")));
        assertNull(service.levelOf(999));
    }

    @Test
    void rateOfFallsBackToOne() {
        when(levelMapper.selectList(any())).thenReturn(List.of(level(2L, "SILVER", 1000, "1.20")));
        assertEquals(new BigDecimal("1.20"), service.rateOf(2000));
        assertEquals(BigDecimal.ONE, service.rateOf(0));
    }

    @Test
    void nextLevelOfReturnsNearestHigherTierOrNull() {
        when(levelMapper.selectList(any())).thenReturn(seeds());
        assertEquals("SILVER", service.nextLevelOf(0).getCode());
        assertEquals("GOLD", service.nextLevelOf(1000).getCode());
        assertNull(service.nextLevelOf(5000));
    }

    @Test
    void mallListTextsReadNaturally() {
        when(levelMapper.selectList(any())).thenReturn(seeds());
        List<Map<String, Object>> list = service.mallList();
        assertEquals("注册即可享受 · 1 倍积分", list.get(0).get("text"));
        assertEquals("成长值满 1000 · 1.2 倍积分", list.get(1).get("text"));
        assertEquals("1.5", list.get(2).get("pointRate"));
    }

    @Test
    void createRejectsInvalidCodeAndRate() {
        BizException badCode = assertThrows(BizException.class,
                () -> service.create(request("银卡-1", "银卡", 1000L, "1.2")));
        assertTrue(badCode.getMessage().contains("等级编码"));
        BizException badRate = assertThrows(BizException.class,
                () -> service.create(request("SILVER", "银卡", 1000L, "11")));
        assertTrue(badRate.getMessage().contains("积分倍率"));
        BizException zeroRate = assertThrows(BizException.class,
                () -> service.create(request("SILVER", "银卡", 1000L, "0")));
        assertTrue(zeroRate.getMessage().contains("积分倍率"));
        verify(levelMapper, never()).insert(any(MemberLevel.class));
    }

    @Test
    void createRejectsDuplicatedCodeAndGrowth() {
        when(levelMapper.selectCount(any())).thenReturn(0L, 1L);
        BizException dupCode = assertThrows(BizException.class,
                () -> service.create(request("SILVER", "银卡", 1000L, "1.2")));
        assertTrue(dupCode.getMessage().contains("等级编码已存在"));
        BizException dupGrowth = assertThrows(BizException.class,
                () -> service.create(request("SILVER", "银卡", 1000L, "1.2")));
        assertTrue(dupGrowth.getMessage().contains("成长值门槛"));
    }

    @Test
    void createNormalizesCodeToUpperCase() {
        when(levelMapper.selectCount(any())).thenReturn(0L);
        service.create(request("vip1", "VIP1", 0L, "1.0"));
        verify(levelMapper).insert(org.mockito.ArgumentMatchers.argThat(
                (MemberLevel saved) -> "VIP1".equals(saved.getCode()) && saved.getEnabled() == 1));
    }

    @Test
    void updateStatusRefusesToDisableLastEnabledTier() {
        MemberLevel only = level(1L, "NORMAL", 0, "1.00");
        when(levelMapper.selectById(1L)).thenReturn(only);
        when(levelMapper.selectList(any())).thenReturn(List.of(only));
        BizException e = assertThrows(BizException.class, () -> service.updateStatus(1L, 0));
        assertTrue(e.getMessage().contains("至少保留"));
        assertEquals(1, only.getEnabled());
    }

    @Test
    void updateStatusRejectsIllegalValue() {
        BizException e = assertThrows(BizException.class, () -> service.updateStatus(1L, 2));
        assertTrue(e.getMessage().contains("启停状态"));
        verify(levelMapper, never()).selectById(any());
    }

    @Test
    void updateAllowsKeepingOwnGrowthMin() {
        MemberLevel silver = level(2L, "SILVER", 1000, "1.20");
        when(levelMapper.selectById(2L)).thenReturn(silver);
        // 排除自身后无重复：门槛 1000 仍可保存
        when(levelMapper.selectCount(any())).thenReturn(0L, 0L);
        service.update(2L, request("silver", "银卡会员", 1000L, "1.3"));
        assertEquals("SILVER", silver.getCode());
        assertEquals(new BigDecimal("1.30"), silver.getPointRate());
        assertFalse(silver.getGrowthMin() < 0);
    }

    private MemberLevelRequest request(String code, String name, Long growthMin, String rate) {
        MemberLevelRequest request = new MemberLevelRequest();
        request.setCode(code);
        request.setName(name);
        request.setGrowthMin(growthMin);
        request.setPointRate(new BigDecimal(rate));
        return request;
    }
}
