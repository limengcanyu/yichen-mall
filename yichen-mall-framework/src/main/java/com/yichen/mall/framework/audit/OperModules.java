package com.yichen.mall.framework.audit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计模块码与中文名的唯一来源（M89）。
 *
 * <p>模块名是「展示名」，接口下发 {@code moduleName} 由这里现查；库里存的是模块码。
 * 新增模块只改这里一处，前端不再维护第二份映射。
 */
public final class OperModules {

    public static final String GOODS = "goods";
    public static final String STOCK = "stock";
    public static final String REFUND = "refund";
    public static final String FINANCE = "finance";
    public static final String MARKETING = "marketing";
    public static final String SHOP = "shop";
    public static final String JOB = "job";

    /** 固定顺序：列表筛选下拉与概览分组都按这个顺序展示。 */
    private static final Map<String, String> NAMES = new LinkedHashMap<>();

    static {
        NAMES.put(GOODS, "商品");
        NAMES.put(STOCK, "库存");
        NAMES.put(REFUND, "售后");
        NAMES.put(FINANCE, "财务");
        NAMES.put(MARKETING, "营销");
        NAMES.put(SHOP, "店铺");
        NAMES.put(JOB, "任务");
    }

    private OperModules() {
    }

    public static List<String> codes() {
        return List.copyOf(NAMES.keySet());
    }

    /** 未知模块码原样返回，前端至少能看出是个码。 */
    public static String nameOf(String code) {
        String name = NAMES.get(code);
        return name == null ? String.valueOf(code) : name;
    }
}
