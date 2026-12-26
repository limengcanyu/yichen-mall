package com.yichen.mall.product.enums;

/**
 * 库存流水变更类型。
 */
public enum StockLogType {

    /** 下单锁定：可用 -n，锁定 +n */
    LOCK(1, "下单锁定"),

    /** 支付成功：锁定 -n（可用已在下单时扣过） */
    PAY(2, "支付扣减"),

    /** 取消/超时回补：可用 +n，锁定 -n */
    RELEASE(3, "取消回补"),

    /** 管理端人工调整可用库存 */
    ADJUST(4, "人工调整"),

    /** 退款回补：退款成功，可用 +n（锁定库存在支付时已释放） */
    REFUND(5, "退款回补"),

    /** 换货回补：商家收到退回商品，可用 +n */
    EXCHANGE_RETURN(6, "换货回补"),

    /** 换货补发：换出新货，可用 -n */
    EXCHANGE_SHIP(7, "换货补发"),

    /** 采购入库：补货单登记到货，可用 +n（只加不减，错数走人工调整） */
    PURCHASE_IN(8, "采购入库"),

    /**
     * 盘点调整（M62）：盘点单确认时按差异量（实盘 − 账面）增减可用库存；
     * 与 {@link #ADJUST} 分开，才能把「点出来的偏差」与「人工改错数」在流水里区分开。
     */
    STOCKTAKE(9, "盘点调整");

    private final int code;
    private final String label;

    StockLogType(int code, String label) {
        this.code = code;
        this.label = label;
    }

    /** 类型文案的唯一实现（M65 点差解释用）；未知类型回落「类型N」，不抛异常。 */
    public static String labelOf(Integer code) {
        if (code == null) {
            return "未知";
        }
        for (StockLogType type : values()) {
            if (type.code == code) {
                return type.label;
            }
        }
        return "类型" + code;
    }

    public int getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }
}
