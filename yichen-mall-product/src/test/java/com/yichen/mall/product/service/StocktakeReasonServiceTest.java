package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.dto.StocktakeRequests;
import com.yichen.mall.product.dto.StocktakeViews;
import com.yichen.mall.product.entity.StocktakeReason;
import com.yichen.mall.product.mapper.StocktakeReasonMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 盘点差异原因字典单测（M64）：方向过滤、编码归一与占用、改名不改码、启停、归因时的三道校验。
 *
 * <p>重点锁定两条与 M28 相反的口径：<b>code 创建后不可改</b>、<b>明细只存 code 不落名称快照</b>。
 */
class StocktakeReasonServiceTest {

    private StocktakeReasonMapper mapper;
    private StocktakeReasonService service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), StocktakeReason.class);
    }

    @BeforeEach
    void setUp() {
        mapper = mock(StocktakeReasonMapper.class);
        service = new StocktakeReasonService(mapper);
        when(mapper.selectCount(any())).thenReturn(0L);
        doAnswer(invocation -> {
            ((StocktakeReason) invocation.getArgument(0)).setId(7L);
            return 1;
        }).when(mapper).insert(any(StocktakeReason.class));
    }

    // ---------- 列表 ----------

    @Test
    void listFiltersByDirectionKeepingBoth() {
        when(mapper.selectList(any())).thenReturn(List.of(
                reason(1L, "RETURN_MISS", "退货未入账", StocktakeReason.DIRECTION_GAIN, 50),
                reason(2L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20),
                reason(3L, "OTHER", "其他", StocktakeReason.DIRECTION_BOTH, 999)));

        List<StocktakeViews.ReasonView> loss = service.list(2);
        assertEquals(2, loss.size());
        assertEquals("LOST", loss.get(0).code());
        assertEquals("盘亏", loss.get(0).directionLabel());
        assertEquals("OTHER", loss.get(1).code());
        assertEquals("通用", loss.get(1).directionLabel());

        List<StocktakeViews.ReasonView> gain = service.list(1);
        assertEquals(2, gain.size());
        assertEquals("RETURN_MISS", gain.get(0).code());
    }

    @Test
    void listKeepsDisabledWhenNoDirectionGiven() {
        StocktakeReason disabled = reason(2L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20);
        disabled.setEnabled(StocktakeReason.DISABLED);
        when(mapper.selectList(any())).thenReturn(List.of(disabled));

        List<StocktakeViews.ReasonView> rows = service.list(null);

        assertEquals(1, rows.size());
        assertEquals(0, rows.get(0).enabled());
    }

    // ---------- 新增 ----------

    @Test
    void createNormalizesCodeAndAppliesDefaults() {
        when(mapper.selectById(7L)).thenReturn(
                reason(7L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20));

        service.create(new StocktakeRequests.ReasonSave(" lost ", "丢失/短少", null, null, null));

        org.mockito.ArgumentCaptor<StocktakeReason> captor =
                org.mockito.ArgumentCaptor.forClass(StocktakeReason.class);
        verify(mapper).insert(captor.capture());
        assertEquals("LOST", captor.getValue().getCode());
        assertEquals(StocktakeReason.DIRECTION_BOTH, captor.getValue().getDirection());
        assertEquals(StocktakeReasonService.DEFAULT_SORT_NO, captor.getValue().getSortNo());
        assertEquals(StocktakeReason.ENABLED, captor.getValue().getEnabled());
    }

    @Test
    void createRejectsBadCode() {
        BizException lower = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.ReasonSave("1ABC", "测试原因", 2, 10, null)));
        assertTrue(lower.getMessage().contains("原因编码必填"));

        BizException single = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.ReasonSave("A", "测试原因", 2, 10, null)));
        assertTrue(single.getMessage().contains("原因编码必填"));

        BizException blank = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.ReasonSave("  ", "测试原因", 2, 10, null)));
        assertTrue(blank.getMessage().contains("原因编码必填"));
        verify(mapper, never()).insert(any(StocktakeReason.class));
    }

    @Test
    void createRejectsDuplicateCode() {
        when(mapper.selectCount(any())).thenReturn(1L);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.ReasonSave("LOST", "丢失/短少", 2, 20, null)));

        assertTrue(ex.getMessage().contains("原因编码已存在：LOST"));
        verify(mapper, never()).insert(any(StocktakeReason.class));
    }

    @Test
    void createRejectsShortOrBlankName() {
        BizException shortName = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.ReasonSave("LOST", "丢", 2, 20, null)));
        assertTrue(shortName.getMessage().contains("原因名称必填"));

        BizException blank = assertThrows(BizException.class,
                () -> service.create(new StocktakeRequests.ReasonSave("LOST", "  ", 2, 20, null)));
        assertTrue(blank.getMessage().contains("原因名称必填"));
    }

    // ---------- 编辑与启停 ----------

    @Test
    void updateKeepsCodeEvenIfSent() {
        StocktakeReason existing = reason(2L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20);
        when(mapper.selectById(2L)).thenReturn(existing);

        service.update(2L, new StocktakeRequests.ReasonSave("RENAMED", "丢失", 3, 25, "改过"));

        assertEquals("LOST", existing.getCode());
        assertEquals("丢失", existing.getName());
        assertEquals(StocktakeReason.DIRECTION_BOTH, existing.getDirection());
        assertEquals(25, existing.getSortNo());
        assertEquals("改过", existing.getRemark());
        verify(mapper).updateById(existing);
    }

    @Test
    void updateStatusDisables() {
        StocktakeReason existing = reason(2L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20);
        when(mapper.selectById(2L)).thenReturn(existing);

        service.updateStatus(2L, 0);

        assertEquals(StocktakeReason.DISABLED, existing.getEnabled());
        verify(mapper).updateById(existing);
    }

    @Test
    void updateStatusRejectsUnknownId() {
        when(mapper.selectById(9L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(9L, 1));

        assertTrue(ex.getMessage().contains("差异原因不存在"));
    }

    // ---------- 归因校验 ----------

    @Test
    void resolveRejectsUnknownCode() {
        when(mapper.selectOne(any())).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.resolveForAssign("LOST", -3));

        assertTrue(ex.getMessage().contains("差异原因不存在"));
    }

    @Test
    void resolveRejectsDisabledReason() {
        StocktakeReason disabled = reason(2L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20);
        disabled.setEnabled(StocktakeReason.DISABLED);
        when(mapper.selectOne(any())).thenReturn(disabled);

        BizException ex = assertThrows(BizException.class, () -> service.resolveForAssign("LOST", -3));

        assertTrue(ex.getMessage().contains("该差异原因已停用"));
    }

    @Test
    void resolveRejectsWrongDirection() {
        when(mapper.selectOne(any())).thenReturn(
                reason(1L, "RETURN_MISS", "退货未入账", StocktakeReason.DIRECTION_GAIN, 50));

        BizException ex = assertThrows(BizException.class,
                () -> service.resolveForAssign("RETURN_MISS", -3));

        assertTrue(ex.getMessage().contains("不适用于盘亏"));
    }

    @Test
    void resolveReturnsNormalizedCode() {
        when(mapper.selectOne(any())).thenReturn(
                reason(2L, "LOST", "丢失/短少", StocktakeReason.DIRECTION_LOSS, 20));

        assertEquals("LOST", service.resolveForAssign(" lost ", -3));
    }

    @Test
    void resolveRejectsMalformedCodeWithoutQuery() {
        BizException ex = assertThrows(BizException.class,
                () -> service.resolveForAssign("lost code!", -3));

        assertTrue(ex.getMessage().contains("差异原因不存在"));
        verify(mapper, never()).selectOne(any());
    }

    // ---------- 静态口径 ----------

    @Test
    void fitsMatchesDirectionOfDiff() {
        assertTrue(StocktakeReason.fits(StocktakeReason.DIRECTION_BOTH, 5));
        assertTrue(StocktakeReason.fits(StocktakeReason.DIRECTION_BOTH, -5));
        assertFalse(StocktakeReason.fits(StocktakeReason.DIRECTION_BOTH, 0));
        assertTrue(StocktakeReason.fits(StocktakeReason.DIRECTION_GAIN, 5));
        assertFalse(StocktakeReason.fits(StocktakeReason.DIRECTION_GAIN, -5));
        assertTrue(StocktakeReason.fits(StocktakeReason.DIRECTION_LOSS, -5));
        assertFalse(StocktakeReason.fits(StocktakeReason.DIRECTION_LOSS, 5));
        assertTrue(StocktakeReasonService.appliesTo(StocktakeReason.DIRECTION_BOTH, 2));
        assertFalse(StocktakeReasonService.appliesTo(StocktakeReason.DIRECTION_GAIN, 2));
    }

    private StocktakeReason reason(Long id, String code, String name, int direction, int sortNo) {
        StocktakeReason reason = new StocktakeReason();
        reason.setId(id);
        reason.setCode(code);
        reason.setName(name);
        reason.setDirection(direction);
        reason.setSortNo(sortNo);
        reason.setEnabled(StocktakeReason.ENABLED);
        return reason;
    }
}
