package com.yichen.mall.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Favorite;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.FavoriteMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 收藏域纯逻辑单测（M24）：幂等收藏、取消、状态、列表拼装与分页入参收敛。
 */
class FavoriteServiceTest {

    private FavoriteMapper favoriteMapper;
    private SpuMapper spuMapper;
    private MemberProductRows memberProductRows;
    private FavoriteService service;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Favorite.class);
    }

    @BeforeEach
    void setUp() {
        favoriteMapper = mock(FavoriteMapper.class);
        spuMapper = mock(SpuMapper.class);
        memberProductRows = mock(MemberProductRows.class);
        service = new FavoriteService(favoriteMapper, spuMapper, memberProductRows);
    }

    @Test
    void addInsertsAndReturnsCount() {
        when(spuMapper.selectById(100L)).thenReturn(spu(100L));
        when(favoriteMapper.selectCount(any())).thenReturn(1L);
        when(favoriteMapper.countByUser(7L)).thenReturn(3);

        Map<String, Object> result = service.add(7L, 100L);

        assertEquals(Boolean.TRUE, result.get("favorited"));
        assertEquals(3, result.get("favoriteCount"));
        ArgumentCaptor<Favorite> captor = ArgumentCaptor.forClass(Favorite.class);
        verify(favoriteMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals(100L, captor.getValue().getSpuId());
        assertEquals(0L, captor.getValue().getTenantId());
    }

    @Test
    void addSwallowsDuplicateKey() {
        when(spuMapper.selectById(100L)).thenReturn(spu(100L));
        when(favoriteMapper.insert(any(Favorite.class))).thenThrow(new DuplicateKeyException("uk_favorite_user_spu"));
        when(favoriteMapper.selectCount(any())).thenReturn(1L);
        when(favoriteMapper.countByUser(7L)).thenReturn(1);

        Map<String, Object> result = service.add(7L, 100L);

        assertEquals(Boolean.TRUE, result.get("favorited"));
    }

    @Test
    void addRejectsMissingSpu() {
        when(spuMapper.selectById(999L)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.add(7L, 999L));
        assertEquals("商品不存在", ex.getMessage());
        verify(favoriteMapper, never()).insert(any(Favorite.class));
    }

    @Test
    void addRejectsIllegalId() {
        assertThrows(BizException.class, () -> service.add(7L, 0L));
        verify(spuMapper, never()).selectById(anyLong());
    }

    @Test
    void cancelReportsNotFavorited() {
        when(favoriteMapper.cancel(7L, 100L)).thenReturn(1);
        when(favoriteMapper.selectCount(any())).thenReturn(0L);
        when(favoriteMapper.countByUser(7L)).thenReturn(0);

        Map<String, Object> result = service.cancel(7L, 100L);

        assertEquals(Boolean.FALSE, result.get("favorited"));
        verify(favoriteMapper).cancel(7L, 100L);
    }

    @Test
    void statusReportsFavorited() {
        when(favoriteMapper.selectCount(any())).thenReturn(1L);
        when(favoriteMapper.countByUser(7L)).thenReturn(5);

        Map<String, Object> result = service.status(7L, 100L);

        assertEquals(Boolean.TRUE, result.get("favorited"));
        assertEquals(5, result.get("favoriteCount"));
        assertEquals(100L, result.get("spuId"));
    }

    @Test
    void pageMergesProductRowsAndClampsPaging() {
        Favorite favorite = new Favorite();
        favorite.setId(11L);
        favorite.setUserId(7L);
        favorite.setSpuId(100L);
        favorite.setCreatedAt(LocalDateTime.of(2026, 12, 21, 10, 0));
        Page<Favorite> page = new Page<>();
        page.setRecords(List.of(favorite));
        page.setTotal(1);
        when(favoriteMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Map<Long, Map<String, Object>> rows = new LinkedHashMap<>();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("spuId", 100L);
        row.put("name", "曜石黑咖啡机");
        row.put("price", new BigDecimal("3999.00"));
        row.put("status", 1);
        row.put("onSale", true);
        rows.put(100L, row);
        when(memberProductRows.bySpuIds(any())).thenReturn(rows);

        PageResult<Map<String, Object>> result = service.page(7L, -5, 100_000);

        assertEquals(1L, result.getTotal());
        Map<String, Object> only = result.getRecords().get(0);
        assertEquals(11L, only.get("favoriteId"));
        assertEquals("曜石黑咖啡机", only.get("name"));
        assertEquals(new BigDecimal("3999.00"), only.get("price"));
        assertEquals(LocalDateTime.of(2026, 12, 21, 10, 0), only.get("favoritedAt"));
        ArgumentCaptor<Page<Favorite>> captor = ArgumentCaptor.forClass(Page.class);
        verify(favoriteMapper).selectPage(captor.capture(), any());
        assertEquals(1L, captor.getValue().getCurrent());
        assertEquals(100L, captor.getValue().getSize());
        assertTrue((Boolean) only.get("onSale"));
        assertFalse(only.containsKey("footprintId"));
    }

    private Spu spu(Long id) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName("曜石黑咖啡机");
        spu.setStatus(1);
        return spu;
    }
}
