package com.yichen.mall.replenish.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;

/**
 * 采购金额算式（M61）：<b>全仓唯一一份</b>。
 *
 * <p>三条硬口径：
 * <ol>
 *   <li><b>缺价为 null，不是 0</b>：件数或单价任一为空即返回 {@code null}——把「没维护成本价」
 *       当 0 相加会让合计变成假数（设计 I2 / I4）；</li>
 *   <li><b>单价取单据快照</b>：调用方传的 {@code unitPrice} 必须是补货单明细上的
 *       {@code cost_price}，不是 {@code pms_sku.cost_price} 现值（改价不回刷历史单，见 I3）；</li>
 *   <li><b>2 位 HALF_UP</b>：与 {@code DECIMAL(14,2)} 列宽一致。</li>
 * </ol>
 *
 * <p>公开 static 而非包内可见：{@code ReplenishViews}（dto 包）的视图工厂也要用同一份算式，
 * 否则会出现「列表金额」与「详情金额」两套算法。
 */
public final class PurchaseAmounts {

    /** 金额小数位（与 {@code DECIMAL(14,2)} 一致）。 */
    public static final int MONEY_SCALE = 2;

    private PurchaseAmounts() {
    }

    /**
     * 行金额 = 件数 × 单价。
     *
     * @param qty       件数（为空按缺价处理）
     * @param unitPrice 快照单价（为空表示未维护成本价）
     * @return 2 位金额；任一入参为空时返回 {@code null}
     */
    public static BigDecimal amountOf(Integer qty, BigDecimal unitPrice) {
        if (qty == null || unitPrice == null) {
            return null;
        }
        return unitPrice.multiply(BigDecimal.valueOf(qty)).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 合计：只有<b>全部</b>行都有金额才返回合计，任一行缺价即 {@code null}（不给部分和）。
     *
     * <p>空集合返回 {@link BigDecimal#ZERO}（空单金额就是 0，不是「算不全」）。
     */
    public static BigDecimal totalOf(Collection<BigDecimal> amounts) {
        if (amounts == null || amounts.isEmpty()) {
            return BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal amount : amounts) {
            if (amount == null) {
                return null;
            }
            total = total.add(amount);
        }
        return total.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
