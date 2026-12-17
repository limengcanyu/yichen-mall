package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.trade.entity.Order;
import com.yichen.mall.trade.mapper.OrderMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 游客资产回收的边界校验与正常迁移。
 */
@ExtendWith(MockitoExtension.class)
class GuestDataMergeServiceTest {

    @Mock
    private CartService cartService;
    @Mock
    private OrderMapper orderMapper;

    /** LambdaUpdateWrapper 需要实体元数据缓存；纯单测无 Spring 容器，手动初始化。 */
    @BeforeAll
    static void initTableMeta() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Order.class);
    }

    @Test
    void ignoresNonNegativeGuestId() {
        GuestDataMergeService.MergeResult result = service().mergeInto(5L, 9L);

        assertEquals(0, result.cartLines());
        assertEquals(0, result.orders());
        verify(cartService, never()).merge(any(), any());
    }

    @Test
    void ignoresNullAndSelfMerge() {
        assertEquals(0, service().mergeInto(null, 9L).orders());
        assertEquals(0, service().mergeInto(-100L, -100L).orders());
        verify(orderMapper, never()).update(any(), any());
    }

    @Test
    void mergesCartAndOrdersForGuest() {
        when(cartService.merge(-100L, 9L)).thenReturn(2);
        when(orderMapper.update(any(), any())).thenReturn(3);

        GuestDataMergeService.MergeResult result = service().mergeInto(-100L, 9L);

        assertEquals(2, result.cartLines());
        assertEquals(3, result.orders());
        verify(cartService).merge(-100L, 9L);
        verify(orderMapper).update(any(), any());
    }

    private GuestDataMergeService service() {
        return new GuestDataMergeService(cartService, orderMapper);
    }
}
