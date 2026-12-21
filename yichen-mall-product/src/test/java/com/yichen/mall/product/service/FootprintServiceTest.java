package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Footprint;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.FootprintMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 足迹域纯逻辑单测（M24）：上架才记录、写时裁剪 200 条、列表拼装、清空。
 */
class FootprintServiceTest {

    private FootprintMapper footprintMapper;
    private SpuMapper spuMapper;
    private MemberProductRows memberProductRows;
    private FootprintService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Footprint.class);
    }

    @BeforeEach
    void setUp() {
        footprintMapper = mock(FootprintMapper.class);
        spuMapper = mock(SpuMapper.class);
        memberProductRows = mock(MemberProductRows.class);
        service = new FootprintService(footprintMapper, spuMapper, memberProductRows);
    }

    @Test
    void recordUpsertsAndTrims() {
        when(spuMapper.selectById(100L)).thenReturn(spu(100L, 1));

        Map<String, Object> result = service.record(7L, 100L);

        assertEquals(Boolean.TRUE, result.get("recorded"));
        verify(footprintMapper).upsert(7L, 100L, 0L);
        verify(footprintMapper).trim(7L, FootprintService.MAX_FOOTPRINTS);
    }

    @Test
    void recordSkipsOffShelfSpu() {
        when(spuMapper.selectById(100L)).thenReturn(spu(100L, 0));

        Map<String, Object> result = service.record(7L, 100L);

        assertEquals(Boolean.FALSE, result.get("recorded"));
        verifyNoInteractions(footprintMapper);
    }

    @Test
    void recordSkipsDeletedSpu() {
        when(spuMapper.selectById(100L)).thenReturn(null);

        Map<String, Object> result = service.record(7L, 100L);

        assertEquals(Boolean.FALSE, result.get("recorded"));
        verify(footprintMapper, never()).upsert(anyLong(), anyLong(), anyLong());
    }

    @Test
    void recordRejectsIllegalId() {
        assertThrows(BizException.class, () -> service.record(7L, null));
        assertThrows(BizException.class, () -> service.record(7L, -1L));
    }

    @Test
    void pageMergesProductRows() {
        Footprint footprint = new Footprint();
        footprint.setId(21L);
        footprint.setUserId(7L);
        footprint.setSpuId(100L);
        footprint.setViewedAt(LocalDateTime.of(2026, 12, 21, 9, 30));
        footprint.setViewCount(4);
        Page<Footprint> page = new Page<>();
        page.setRecords(List.of(footprint));
        page.setTotal(1);
        when(footprintMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Map<Long, Map<String, Object>> rows = new LinkedHashMap<>();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("spuId", 100L);
        row.put("name", "曜石黑咖啡机");
        row.put("price", new BigDecimal("3999.00"));
        row.put("onSale", true);
        rows.put(100L, row);
        when(memberProductRows.bySpuIds(any())).thenReturn(rows);

        PageResult<Map<String, Object>> result = service.page(7L, 1, 10);

        Map<String, Object> only = result.getRecords().get(0);
        assertEquals(21L, only.get("footprintId"));
        assertEquals(4, only.get("viewCount"));
        assertEquals(LocalDateTime.of(2026, 12, 21, 9, 30), only.get("viewedAt"));
        assertEquals(new BigDecimal("3999.00"), only.get("price"));
        assertEquals(1L, result.getTotal());
    }

    @Test
    void clearReturnsCount() {
        when(footprintMapper.clear(7L)).thenReturn(12);

        Map<String, Object> result = service.clear(7L);

        assertEquals(12, result.get("cleared"));
        verify(footprintMapper).clear(7L);
    }

    private Spu spu(Long id, Integer status) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName("曜石黑咖啡机");
        spu.setStatus(status);
        return spu;
    }
}
