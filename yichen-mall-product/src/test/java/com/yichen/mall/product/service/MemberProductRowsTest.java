package com.yichen.mall.product.service;

import com.yichen.mall.product.dto.SpuMinPrice;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SkuMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 收藏/足迹列表的商品行拼装：价格只取最低 SKU 价，SPU 被删也留一行置灰占位。
 */
class MemberProductRowsTest {

    private static final long TENANT_ID = 0L;

    private SpuMapper spuMapper;
    private SkuMapper skuMapper;
    private MemberProductRows rows;

    @BeforeEach
    void setUp() {
        spuMapper = mock(SpuMapper.class);
        skuMapper = mock(SkuMapper.class);
        rows = new MemberProductRows(spuMapper, skuMapper);
    }

    private static Spu spu(Long id, String name, Integer status, Integer soldCount) {
        Spu spu = new Spu();
        spu.setId(id);
        spu.setName(name);
        spu.setSubTitle("副标题");
        spu.setMainImage("a.jpg");
        spu.setStatus(status);
        spu.setSoldCount(soldCount);
        return spu;
    }

    private static SpuMinPrice minPrice(Long spuId, String price) {
        SpuMinPrice row = new SpuMinPrice();
        row.setSpuId(spuId);
        row.setMinPrice(new BigDecimal(price));
        return row;
    }

    @Test
    void emptyInputSkipsQueries() {
        assertTrue(rows.bySpuIds(null).isEmpty());
        assertTrue(rows.bySpuIds(List.of()).isEmpty());
        verify(spuMapper, never()).selectBatchIds(anyCollection());
    }

    @Test
    void buildsRowsWithLowestSkuPrice() {
        when(spuMapper.selectBatchIds(anyCollection())).thenReturn(List.of(spu(100L, "茶杯", 1, 7)));
        when(skuMapper.selectMinPrices(anyCollection(), eq(TENANT_ID)))
                .thenReturn(List.of(minPrice(100L, "19.90")));

        Map<Long, Map<String, Object>> result = rows.bySpuIds(Set.of(100L));

        Map<String, Object> row = result.get(100L);
        assertEquals("茶杯", row.get("name"));
        assertEquals(new BigDecimal("19.90"), row.get("price"));
        assertEquals(7, row.get("soldCount"));
        assertEquals(1, row.get("status"));
        assertEquals(Boolean.TRUE, row.get("onSale"));
    }

    @Test
    void offSaleSpuKeepsRowButMarksNotOnSale() {
        when(spuMapper.selectBatchIds(anyCollection())).thenReturn(List.of(spu(100L, "茶杯", 0, null)));
        when(skuMapper.selectMinPrices(anyCollection(), eq(TENANT_ID))).thenReturn(List.of());

        Map<String, Object> row = rows.bySpuIds(List.of(100L)).get(100L);

        assertEquals(0, row.get("status"));
        assertEquals(Boolean.FALSE, row.get("onSale"));
        assertEquals(0, row.get("soldCount"));
        assertNull(row.get("price"));
    }

    @Test
    void missingSpuBecomesPlaceholderRow() {
        when(spuMapper.selectBatchIds(anyCollection())).thenReturn(List.of());
        when(skuMapper.selectMinPrices(anyCollection(), eq(TENANT_ID))).thenReturn(List.of());

        Map<String, Object> row = rows.bySpuIds(List.of(404L)).get(404L);

        assertEquals(MemberProductRows.INVALID_NAME, row.get("name"));
        assertEquals(0, row.get("status"));
        assertEquals(Boolean.FALSE, row.get("onSale"));
        assertNull(row.get("price"));
    }

    @Test
    void nullMinPriceRowsAndNullStatusAreTolerated() {
        Spu spu = spu(100L, "茶杯", null, 3);
        when(spuMapper.selectBatchIds(anyCollection())).thenReturn(List.of(spu));
        when(skuMapper.selectMinPrices(anyCollection(), eq(TENANT_ID))).thenReturn(null);

        Map<String, Object> row = rows.bySpuIds(List.of(100L)).get(100L);

        assertEquals(0, row.get("status"));
        assertFalse((Boolean) row.get("onSale"));
        assertNull(row.get("price"));
    }
}
