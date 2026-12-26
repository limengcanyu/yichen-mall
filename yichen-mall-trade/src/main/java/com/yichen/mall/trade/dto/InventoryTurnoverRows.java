package com.yichen.mall.trade.dto;

/**
 * 库存周转分析（M66）的两条查询行类型。
 *
 * <p>record 走<b>位置映射</b>（不认 {@code AS} 别名），构造器参数顺序必须与 SQL 列顺序一致，
 * 同 {@link OrderItemExportRow}。
 *
 * <p>两个查询都只看「已支付」：{@code oms_order.pay_time} 落在区间内即计数，**后续退款、取消、
 * 超时都不回退**——与 {@code pms_spu.sold_count} 同口径，因此不能与 M26 看板的 GMV（含退款）互相校验。
 */
public final class InventoryTurnoverRows {

    private InventoryTurnoverRows() {
    }

    /** 区间销量按 SKU 聚合：无销量的 SKU 不出行，由服务层按 0 补齐。 */
    public record SkuSold(
            Long skuId,
            Long soldQty) {
    }

    /** 单 SKU 按月销量：空月不出行，由服务层按 0 补齐。 */
    public record MonthSold(
            String month,
            Long soldQty) {
    }
}
