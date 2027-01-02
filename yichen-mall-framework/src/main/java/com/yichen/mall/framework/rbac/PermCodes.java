package com.yichen.mall.framework.rbac;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端权限点唯一真源（M91）。
 *
 * <p>权限点是「模块 + 动作」两段（{@code order:ship}），粒度取舍见 {@code docs/设计_M91-管理端RBAC权限.md} §2.1：
 * 249 个端点逐个配点没人配得明白，页面级又太粗（订单页的「查看」与「发货」必须能分开）。
 *
 * <p>本枚举是点定义的唯一来源，数据库只存「角色勾了哪些 code」，不存点的中文名与分组——
 * 表里有点、代码里没实现是最难查的孤儿权限，所以定义只能长在代码里。
 */
public enum PermCodes {

    DASHBOARD_VIEW("dashboard:view", "工作台", "查看工作台"),
    CATALOG_VIEW("catalog:view", "商品", "查看商品与分类"),
    CATALOG_EDIT("catalog:edit", "商品", "维护商品与分类"),
    STOCK_VIEW("stock:view", "库存", "查看库存与流水"),
    STOCK_ADJUST("stock:adjust", "库存", "调整库存"),
    STOCKTAKE_VIEW("stocktake:view", "库存", "查看盘点"),
    STOCKTAKE_MANAGE("stocktake:manage", "库存", "管理盘点"),
    ORDER_VIEW("order:view", "订单", "查看订单"),
    ORDER_SHIP("order:ship", "订单", "订单发货"),
    ORDER_EDIT("order:edit", "订单", "处理订单（取消/备注/开票）"),
    REFUND_VIEW("refund:view", "售后", "查看售后"),
    REFUND_AUDIT("refund:audit", "售后", "审核售后"),
    MEMBER_VIEW("member:view", "会员", "查看会员"),
    MEMBER_EDIT("member:edit", "会员", "维护会员与等级"),
    MKT_VIEW("mkt:view", "营销", "查看营销"),
    MKT_EDIT("mkt:edit", "营销", "维护营销"),
    COMMENT_VIEW("comment:view", "评价", "查看评价"),
    COMMENT_MODERATE("comment:moderate", "评价", "处理评价"),
    PURCHASE_VIEW("purchase:view", "采购", "查看采购"),
    PURCHASE_EDIT("purchase:edit", "采购", "维护采购"),
    FINANCE_VIEW("finance:view", "财务", "查看财务"),
    FINANCE_EDIT("finance:edit", "财务", "财务制单"),
    SYSTEM_VIEW("system:view", "系统", "查看系统运维"),
    SYSTEM_MANAGE("system:manage", "系统", "运维操作"),
    RBAC_MANAGE("rbac:manage", "系统", "角色与管理员"),
    TENANT_MANAGE("tenant:manage", "系统", "店铺管理");

    /** 分组固定顺序：前端勾选树按这个顺序折叠展示。 */
    private static final List<String> GROUP_ORDER = List.of(
            "工作台", "商品", "库存", "订单", "售后", "会员", "营销", "评价", "采购", "财务", "系统");

    private static final Map<String, PermCodes> BY_CODE = new LinkedHashMap<>();

    static {
        for (PermCodes perm : values()) {
            BY_CODE.put(perm.code, perm);
        }
    }

    private final String code;
    private final String group;
    private final String name;

    PermCodes(String code, String group, String name) {
        this.code = code;
        this.group = group;
        this.name = name;
    }

    public String code() {
        return code;
    }

    public String group() {
        return group;
    }

    /** 中文名（不能叫 name()——{@link Enum#name()} 是 final）。 */
    public String title() {
        return name;
    }

    public static List<PermCodes> all() {
        return List.of(values());
    }

    public static List<String> codes() {
        return new ArrayList<>(BY_CODE.keySet());
    }

    public static PermCodes byCode(String code) {
        return BY_CODE.get(code);
    }

    public static boolean contains(String code) {
        return BY_CODE.containsKey(code);
    }

    /** 中文名；未知 code 原样返回（前端至少能看出是个码）。 */
    public static String nameOf(String code) {
        PermCodes perm = BY_CODE.get(code);
        return perm == null ? String.valueOf(code) : perm.name;
    }

    /** 分组 → 该组下的点（按枚举声明顺序）。 */
    public static Map<String, List<PermCodes>> groups() {
        Map<String, List<PermCodes>> grouped = new LinkedHashMap<>();
        for (String group : GROUP_ORDER) {
            grouped.put(group, new ArrayList<>());
        }
        for (PermCodes perm : values()) {
            grouped.computeIfAbsent(perm.group, key -> new ArrayList<>()).add(perm);
        }
        return grouped;
    }
}
