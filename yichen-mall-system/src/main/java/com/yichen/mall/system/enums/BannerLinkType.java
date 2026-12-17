package com.yichen.mall.system.enums;

/**
 * 运营位点击去向。
 */
public enum BannerLinkType {

    /** 不跳转，纯展示 */
    NONE,

    /** 商品详情 */
    PRODUCT,

    /** 分类列表 */
    CATEGORY;

    /**
     * 解析字符串，不合法返回 {@code null} 交给调用方报错。
     */
    public static BannerLinkType of(String value) {
        if (value == null || value.isBlank()) {
            return NONE;
        }
        for (BannerLinkType type : values()) {
            if (type.name().equalsIgnoreCase(value.trim())) {
                return type;
            }
        }
        return null;
    }
}
