package com.yichen.mall.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.product.service.SkuReferenceChecker;
import com.yichen.mall.trade.entity.OrderItem;
import com.yichen.mall.trade.mapper.OrderItemMapper;
import org.springframework.stereotype.Component;

/**
 * 用订单明细判断 SKU 是否已卖出过。
 *
 * <p>商品模块通过 {@link SkuReferenceChecker} 端口反向调用，避免 product → trade 的依赖。
 */
@Component
public class SkuOrderReferenceChecker implements SkuReferenceChecker {

    private final OrderItemMapper orderItemMapper;

    public SkuOrderReferenceChecker(OrderItemMapper orderItemMapper) {
        this.orderItemMapper = orderItemMapper;
    }

    @Override
    public boolean isReferencedByOrder(Long skuId) {
        if (skuId == null) {
            return false;
        }
        return orderItemMapper.selectCount(new LambdaQueryWrapper<OrderItem>()
                .eq(OrderItem::getSkuId, skuId)) > 0;
    }
}
