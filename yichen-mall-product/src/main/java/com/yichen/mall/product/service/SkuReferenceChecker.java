package com.yichen.mall.product.service;

/**
 * SKU 外域引用检查端口。
 *
 * <p>商品模块不能反向依赖交易模块（依赖方向是 trade → product），
 * 因此「该 SKU 是否被订单引用」由交易模块实现本接口后注入，
 * 商品模块只面向接口做删除保护。
 */
public interface SkuReferenceChecker {

    /**
     * @return true 表示已有订单明细引用该 SKU，不能删除
     */
    boolean isReferencedByOrder(Long skuId);
}
