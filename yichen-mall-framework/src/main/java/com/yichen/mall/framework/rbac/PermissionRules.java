package com.yichen.mall.framework.rbac;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 请求 → 权限点映射（M91）：{@code (method, path)} 一个纯函数，判据唯一。
 *
 * <p>为什么是规则表而不是给 249 个方法逐个加注解：漏挂一个注解就是越权，而漏一条规则会被
 * {@code PermissionRulesTest} 的静态全覆盖检查抓住。规则集中在一处也方便审计演进。
 *
 * <p>只处理 {@code /api/admin/**}：登录、会员、买家接口的隔离由 {@code AuthInterceptor} 的
 * {@code role} 三段前缀负责，权限点是 ADMIN 内部的第二层。
 */
public final class PermissionRules {

    private static final String ADMIN_BASE = "/api/admin";

    /** 白名单：登录即用，不设权限点（附件上传、我的权限、权限点清单）。 */
    private static final Set<String> WHITELIST = Set.of("files", "me", "permissions");

    /**
     * 资源段 → 模块键。模块键只用于拼 {@code view/edit} 两个点，不做业务含义。
     *
     * <p>遇到 {@code /api/admin} 下新加的资源段忘了登记，{@code PermissionRulesTest} 会红。
     */
    private static final Map<String, String> MODULES = new LinkedHashMap<>();

    /** 特例：同一资源段里读写落点不同（发货、调库存）。 */
    private static final Map<String, String> VIEW_CODES = new LinkedHashMap<>();
    private static final Map<String, String> EDIT_CODES = new LinkedHashMap<>();

    static {
        MODULES.put("dashboard", "dashboard");
        MODULES.put("categories", "catalog");
        MODULES.put("spus", "catalog");
        MODULES.put("skus", "catalog");
        MODULES.put("stock-logs", "stock");
        MODULES.put("inventory", "stock");
        MODULES.put("stocktakes", "stocktake");
        MODULES.put("stocktake-reasons", "stocktake");
        MODULES.put("orders", "order");
        MODULES.put("order-invoices", "order");
        MODULES.put("refunds", "refund");
        MODULES.put("refund-reasons", "refund");
        MODULES.put("refund-analysis", "refund");
        MODULES.put("members", "member");
        MODULES.put("member-levels", "member");
        MODULES.put("sign-in-rule", "member");
        MODULES.put("coupons", "mkt");
        MODULES.put("promotions", "mkt");
        MODULES.put("flash-sales", "mkt");
        MODULES.put("point-exchanges", "mkt");
        MODULES.put("banners", "mkt");
        MODULES.put("freight-rule", "mkt");
        MODULES.put("comment-reward-rule", "mkt");
        MODULES.put("discount", "mkt");
        MODULES.put("comments", "comment");
        MODULES.put("consults", "comment");
        MODULES.put("suppliers", "purchase");
        MODULES.put("replenish", "purchase");
        MODULES.put("purchase-returns", "purchase");
        MODULES.put("supplier-reconcile", "purchase");
        MODULES.put("supplier-eval", "purchase");
        MODULES.put("supplier-quality", "purchase");
        MODULES.put("payables", "finance");
        MODULES.put("prepayments", "finance");
        MODULES.put("prepayment-refunds", "finance");
        MODULES.put("payment-accounts", "finance");
        MODULES.put("expenses", "finance");
        MODULES.put("cash-transfers", "finance");
        MODULES.put("account-closes", "finance");
        MODULES.put("bank-statements", "finance");
        MODULES.put("purchase-invoices", "finance");
        MODULES.put("settlements", "finance");
        MODULES.put("recon", "finance");
        MODULES.put("payments", "finance");
        MODULES.put("oper-logs", "system");
        MODULES.put("job-runs", "system");
        MODULES.put("consistency", "system");
        MODULES.put("notices", "system");
        MODULES.put("roles", "rbac");
        MODULES.put("users", "rbac");
        MODULES.put("tenants", "tenant");

        VIEW_CODES.put("dashboard", PermCodes.DASHBOARD_VIEW.code());
        VIEW_CODES.put("catalog", PermCodes.CATALOG_VIEW.code());
        VIEW_CODES.put("stock", PermCodes.STOCK_VIEW.code());
        VIEW_CODES.put("stocktake", PermCodes.STOCKTAKE_VIEW.code());
        VIEW_CODES.put("order", PermCodes.ORDER_VIEW.code());
        VIEW_CODES.put("refund", PermCodes.REFUND_VIEW.code());
        VIEW_CODES.put("member", PermCodes.MEMBER_VIEW.code());
        VIEW_CODES.put("mkt", PermCodes.MKT_VIEW.code());
        VIEW_CODES.put("comment", PermCodes.COMMENT_VIEW.code());
        VIEW_CODES.put("purchase", PermCodes.PURCHASE_VIEW.code());
        VIEW_CODES.put("finance", PermCodes.FINANCE_VIEW.code());
        VIEW_CODES.put("system", PermCodes.SYSTEM_VIEW.code());
        VIEW_CODES.put("rbac", PermCodes.RBAC_MANAGE.code());
        VIEW_CODES.put("tenant", PermCodes.TENANT_MANAGE.code());

        EDIT_CODES.put("dashboard", PermCodes.DASHBOARD_VIEW.code());
        EDIT_CODES.put("catalog", PermCodes.CATALOG_EDIT.code());
        EDIT_CODES.put("stock", PermCodes.STOCK_ADJUST.code());
        EDIT_CODES.put("stocktake", PermCodes.STOCKTAKE_MANAGE.code());
        EDIT_CODES.put("order", PermCodes.ORDER_EDIT.code());
        EDIT_CODES.put("refund", PermCodes.REFUND_AUDIT.code());
        EDIT_CODES.put("member", PermCodes.MEMBER_EDIT.code());
        EDIT_CODES.put("mkt", PermCodes.MKT_EDIT.code());
        EDIT_CODES.put("comment", PermCodes.COMMENT_MODERATE.code());
        EDIT_CODES.put("purchase", PermCodes.PURCHASE_EDIT.code());
        EDIT_CODES.put("finance", PermCodes.FINANCE_EDIT.code());
        EDIT_CODES.put("system", PermCodes.SYSTEM_MANAGE.code());
        EDIT_CODES.put("rbac", PermCodes.RBAC_MANAGE.code());
        EDIT_CODES.put("tenant", PermCodes.TENANT_MANAGE.code());
    }

    private PermissionRules() {
    }

    /**
     * 本次请求需要哪个权限点。
     *
     * @return 权限点 code；{@code null} 表示无需校验（非管理端路径、白名单、路径为空）
     */
    public static String of(String method, String path) {
        if (path == null || !path.startsWith(ADMIN_BASE)) {
            return null;
        }
        String rest = path.substring(ADMIN_BASE.length());
        if (rest.isEmpty() || "/".equals(rest)) {
            return null;
        }
        String[] segments = rest.split("/");
        int from = 0;
        while (from < segments.length && segments[from].isEmpty()) {
            from++;
        }
        if (from >= segments.length) {
            return null;
        }
        String seg1 = segments[from];
        String seg2 = from + 1 < segments.length ? segments[from + 1] : "";
        String seg3 = from + 2 < segments.length ? segments[from + 2] : "";

        if (WHITELIST.contains(seg1)) {
            return null;
        }
        // 发货：/orders/ship/import*、/orders/{id}/ship 都归 order:ship
        if ("orders".equals(seg1) && ("ship".equals(seg2) || "ship".equals(seg3))) {
            return PermCodes.ORDER_SHIP.code();
        }
        // 调库存：/skus/{id}/stock、/skus/stock/import*、/skus/stock/import/preview
        if ("skus".equals(seg1) && (seg2.startsWith("stock") || seg3.startsWith("stock"))) {
            return PermCodes.STOCK_ADJUST.code();
        }
        // 库存流水的写操作是人工调库存；读仍是 stock:view
        if ("stock-logs".equals(seg1) && !isRead(method)) {
            return PermCodes.STOCK_ADJUST.code();
        }

        String module = MODULES.get(seg1);
        if (module == null) {
            // 未登记的资源段：静态检查会抓；运行时兜底到最严，宁可让人找管理员，也不放行
            return PermCodes.RBAC_MANAGE.code();
        }
        return isRead(method) ? VIEW_CODES.get(module) : EDIT_CODES.get(module);
    }

    static boolean isRead(String method) {
        return method == null || "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)
                || "OPTIONS".equalsIgnoreCase(method);
    }

    /** 已登记的资源段（静态检查与单测用）。 */
    public static Set<String> knownSegments() {
        return MODULES.keySet();
    }

    /** 白名单资源段（静态检查与单测用）。 */
    public static Set<String> whitelist() {
        return WHITELIST;
    }
}
