package com.yichen.mall.consistency;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一致性巡检的 15 项检查（M92）：编码、文案、级别、口径与 SQL 的**唯一来源**。
 *
 * <p>每项两个 SQL：{@link Check#countSql()} 数违规条数、{@link Check#sampleSql()} 取前 5 条样本。
 * 两条 SQL 的 {@code FROM / WHERE} 必须一致——改口径时两处一起改，{@code ConsistencySqlTest} 会核对
 * 「样本 SQL 以计数 SQL 的条件为子集」这类粗心错误（做法：断言两边都含同一组关键判据片段）。
 *
 * <p>三条硬约束：
 * <ol>
 *   <li><b>只读</b>：这里只允许 {@code SELECT}，不允许任何写语句——巡检不能成为第二个写入口。</li>
 *   <li><b>不写 tenant 条件</b>：租户插件会改写每一张表（含派生表与子查询），手写 tenant 会与之打架（守 R1）。</li>
 *   <li><b>逻辑删自己写</b>：注解 SQL 不走 MyBatis-Plus 的 {@code deleted = 0} 自动拼接，每张表都要显式带。</li>
 * </ol>
 */
public final class ConsistencyChecks {

    /** 级别：高（直接错钱错货）。 */
    public static final int SEVERITY_HIGH = 1;
    /** 级别：中（流程卡住或口径漂移）。 */
    public static final int SEVERITY_MEDIUM = 2;
    /** 级别：低（噪音 / 可容忍）。 */
    public static final int SEVERITY_LOW = 3;

    /** 领域分组（页面按它分块）。 */
    public static final String DOMAIN_ORDER = "order";
    public static final String DOMAIN_STOCK = "stock";
    public static final String DOMAIN_POINT = "point";
    public static final String DOMAIN_MKT = "mkt";
    public static final String DOMAIN_PURCHASE = "purchase";
    public static final String DOMAIN_FINANCE = "finance";
    public static final String DOMAIN_SYSTEM = "system";

    /** 计入售后额度的状态：与 M87 归因同一份口径（2 拒绝 / 3 撤销 / 9 超时关闭不计）。 */
    public static final String REFUND_COUNTED_STATUS = "0,1,4,5,6,7,8";

    /**
     * 一项检查的定义。
     *
     * @param code        编码（大写下划线，前后端与文档共用）
     * @param title       中文名
     * @param domain      领域分组，取 {@code DOMAIN_*}
     * @param severity    1 高 / 2 中 / 3 低
     * @param description 一句话口径（为什么两边必须相等）
     * @param hint        出问题后去哪页处理
     * @param countSql    计数 SQL（返回单个数字）
     * @param sampleSql   样本 SQL（返回前 5 条，列名即页面表头）
     */
    public record Check(String code, String title, String domain, int severity,
                        String description, String hint, String countSql, String sampleSql) {
    }

    private static final Map<String, Check> CHECKS = new LinkedHashMap<>();

    static {
        // A 售后与额度 ------------------------------------------------------
        add(new Check("ORDER_REFUND_OVER", "售后额度超上限", DOMAIN_ORDER, SEVERITY_HIGH,
                "已退金额不得超过「实付 − 运费」：运费不退，售后额度只在商品实付里扣。",
                "售后与退款 → 按订单号筛，核对退款记录",
                """
                SELECT COUNT(*) FROM oms_order
                WHERE deleted = 0 AND refunded_amount > pay_amount - freight_amount
                """,
                """
                SELECT id, order_no, pay_amount, freight_amount, refunded_amount,
                       refunded_amount - (pay_amount - freight_amount) AS overflow
                FROM oms_order
                WHERE deleted = 0 AND refunded_amount > pay_amount - freight_amount
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("REFUND_AMOUNT_MISMATCH", "订单已退金额与售后单合计不一致", DOMAIN_ORDER, SEVERITY_HIGH,
                "oms_order.refunded_amount 是占用式累加，必须等于计入状态的售后单金额之和；"
                        + "不等说明有售后单没占额度，或额度没被释放。",
                "售后与退款 → 按订单号筛，逐张核对金额",
                """
                SELECT COUNT(*) FROM oms_order o
                LEFT JOIN (SELECT order_id, SUM(amount) AS total FROM oms_refund
                           WHERE deleted = 0 AND status IN (0,1,4,5,6,7,8) GROUP BY order_id) r
                       ON r.order_id = o.id
                WHERE o.deleted = 0 AND o.refunded_amount <> COALESCE(r.total, 0)
                """,
                """
                SELECT o.id, o.order_no, o.refunded_amount, COALESCE(r.total, 0) AS refund_total,
                       o.refunded_amount - COALESCE(r.total, 0) AS gap
                FROM oms_order o
                LEFT JOIN (SELECT order_id, SUM(amount) AS total FROM oms_refund
                           WHERE deleted = 0 AND status IN (0,1,4,5,6,7,8) GROUP BY order_id) r
                       ON r.order_id = o.id
                WHERE o.deleted = 0 AND o.refunded_amount <> COALESCE(r.total, 0)
                ORDER BY o.id DESC LIMIT 5
                """));

        add(new Check("REFUND_IN_PROGRESS_DUP", "同订单多张进行中售后单", DOMAIN_ORDER, SEVERITY_MEDIUM,
                "同一订单同时只允许一张进行中售后单（状态 0/4/5/6/8）；多于一张说明名额校验被绕过，"
                        + "后续额度与库存回补会重复计算。",
                "售后与退款 → 按订单号筛，关闭多余的那张",
                """
                SELECT COUNT(*) FROM (
                    SELECT order_id FROM oms_refund
                    WHERE deleted = 0 AND status IN (0,4,5,6,8)
                    GROUP BY order_id HAVING COUNT(*) > 1
                ) t
                """,
                """
                SELECT order_id, MAX(order_no) AS order_no, COUNT(*) AS in_progress
                FROM oms_refund
                WHERE deleted = 0 AND status IN (0,4,5,6,8)
                GROUP BY order_id HAVING COUNT(*) > 1
                ORDER BY order_id DESC LIMIT 5
                """));

        // B 库存 -----------------------------------------------------------
        add(new Check("STOCK_NEGATIVE", "库存或锁定量为负", DOMAIN_STOCK, SEVERITY_HIGH,
                "pms_sku.stock 与 locked_stock 都不该为负：负库存意味着扣减发生在回补之后，或回补重复。",
                "库存流水 → 按 SKU 查最近流水",
                """
                SELECT COUNT(*) FROM pms_sku
                WHERE deleted = 0 AND (stock < 0 OR locked_stock < 0)
                """,
                """
                SELECT id, sku_no, name, stock, locked_stock
                FROM pms_sku
                WHERE deleted = 0 AND (stock < 0 OR locked_stock < 0)
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("STOCK_LOCK_OVER", "锁定量超过总库存", DOMAIN_STOCK, SEVERITY_HIGH,
                "locked_stock ≤ stock 是硬不变量：锁定量是按待支付订单累加的，超过总库存就是把卖不出去的货卖了两遍。",
                "库存流水 → 按 SKU 查最近流水",
                """
                SELECT COUNT(*) FROM pms_sku
                WHERE deleted = 0 AND locked_stock > stock
                """,
                """
                SELECT id, sku_no, name, stock, locked_stock, locked_stock - stock AS over_locked
                FROM pms_sku
                WHERE deleted = 0 AND locked_stock > stock
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("STOCKTAKE_DIFF_NO_LOG", "盘点确认后漏写调整流水", DOMAIN_STOCK, SEVERITY_MEDIUM,
                "盘点单确认（status=3）时，每一行有差异的 SKU 都应写一条 pms_stock_log（change_type=9、单号=盘点单号）；"
                        + "缺行说明库存被改了却没有痕迹。",
                "库存盘点 → 打开该盘点单看流水",
                """
                SELECT COUNT(*) FROM pms_stocktake_item i
                JOIN pms_stocktake s ON s.id = i.stocktake_id AND s.deleted = 0 AND s.status = 3
                WHERE i.deleted = 0 AND i.counted_qty IS NOT NULL AND i.counted_qty <> i.book_qty
                  AND NOT EXISTS (SELECT 1 FROM pms_stock_log l
                                  WHERE l.deleted = 0 AND l.change_type = 9
                                    AND l.order_no = s.stocktake_no COLLATE utf8mb4_unicode_ci
                                    AND l.sku_id = i.sku_id)
                """,
                """
                SELECT i.id, s.stocktake_no, i.sku_id, i.sku_no, i.book_qty, i.counted_qty
                FROM pms_stocktake_item i
                JOIN pms_stocktake s ON s.id = i.stocktake_id AND s.deleted = 0 AND s.status = 3
                WHERE i.deleted = 0 AND i.counted_qty IS NOT NULL AND i.counted_qty <> i.book_qty
                  AND NOT EXISTS (SELECT 1 FROM pms_stock_log l
                                  WHERE l.deleted = 0 AND l.change_type = 9
                                    AND l.order_no = s.stocktake_no COLLATE utf8mb4_unicode_ci
                                    AND l.sku_id = i.sku_id)
                ORDER BY i.id DESC LIMIT 5
                """));

        // C 积分与券 -------------------------------------------------------
        add(new Check("POINT_BALANCE_MISMATCH", "积分余额与流水合计不一致", DOMAIN_POINT, SEVERITY_HIGH,
                "ums_point_account.points 必须等于该会员全部积分流水的合计（流水 points 本身带符号）；"
                        + "不等说明有发放或扣减没落流水，或落了流水没改余额。",
                "会员 → 详情看积分流水",
                """
                SELECT COUNT(*) FROM ums_point_account a
                LEFT JOIN (SELECT member_id, SUM(points) AS total FROM ums_point_log
                           WHERE deleted = 0 GROUP BY member_id) l ON l.member_id = a.member_id
                WHERE a.deleted = 0 AND a.points <> COALESCE(l.total, 0)
                """,
                """
                SELECT a.id, a.member_id, a.points, COALESCE(l.total, 0) AS log_total,
                       a.points - COALESCE(l.total, 0) AS gap
                FROM ums_point_account a
                LEFT JOIN (SELECT member_id, SUM(points) AS total FROM ums_point_log
                           WHERE deleted = 0 GROUP BY member_id) l ON l.member_id = a.member_id
                WHERE a.deleted = 0 AND a.points <> COALESCE(l.total, 0)
                ORDER BY a.id DESC LIMIT 5
                """));

        add(new Check("POINT_LOCKED_MISMATCH", "冻结积分与待支付订单不一致", DOMAIN_POINT, SEVERITY_MEDIUM,
                "locked_points 只在待支付订单上冻结，必须等于该会员全部「待支付」订单的 points_used 之和；"
                        + "不等说明取消/超时没释放，或重复释放。",
                "订单管理 → 按会员筛待支付订单",
                """
                SELECT COUNT(*) FROM ums_point_account a
                LEFT JOIN (SELECT user_id, SUM(points_used) AS frozen FROM oms_order
                           WHERE deleted = 0 AND status = 0 GROUP BY user_id) o ON o.user_id = a.member_id
                WHERE a.deleted = 0 AND a.locked_points <> COALESCE(o.frozen, 0)
                """,
                """
                SELECT a.id, a.member_id, a.locked_points, COALESCE(o.frozen, 0) AS order_frozen,
                       a.locked_points - COALESCE(o.frozen, 0) AS gap
                FROM ums_point_account a
                LEFT JOIN (SELECT user_id, SUM(points_used) AS frozen FROM oms_order
                           WHERE deleted = 0 AND status = 0 GROUP BY user_id) o ON o.user_id = a.member_id
                WHERE a.deleted = 0 AND a.locked_points <> COALESCE(o.frozen, 0)
                ORDER BY a.id DESC LIMIT 5
                """));

        add(new Check("COUPON_ISSUED_MISMATCH", "券发放计数与实际领取不一致", DOMAIN_MKT, SEVERITY_MEDIUM,
                "mkt_coupon.issued_count 靠条件自增守「发放上限」，必须等于实际领取行数；"
                        + "不等说明发放上限已经失真（多发了或提前售罄）。",
                "营销 → 优惠券 → 看模板详情",
                """
                SELECT COUNT(*) FROM mkt_coupon c
                LEFT JOIN (SELECT coupon_id, COUNT(*) AS cnt FROM mkt_user_coupon
                           WHERE deleted = 0 GROUP BY coupon_id) u ON u.coupon_id = c.id
                WHERE c.deleted = 0 AND c.issued_count <> COALESCE(u.cnt, 0)
                """,
                """
                SELECT c.id, c.name, c.issued_count, COALESCE(u.cnt, 0) AS claimed,
                       c.issued_count - COALESCE(u.cnt, 0) AS gap
                FROM mkt_coupon c
                LEFT JOIN (SELECT coupon_id, COUNT(*) AS cnt FROM mkt_user_coupon
                           WHERE deleted = 0 GROUP BY coupon_id) u ON u.coupon_id = c.id
                WHERE c.deleted = 0 AND c.issued_count <> COALESCE(u.cnt, 0)
                ORDER BY c.id DESC LIMIT 5
                """));

        // D 单据状态与流程 --------------------------------------------------
        add(new Check("ORDER_SHIP_NO_TIME", "已发货订单缺发货时间", DOMAIN_ORDER, SEVERITY_MEDIUM,
                "发货状态与 ship_time 在同一条 UPDATE 里写（M19），出现「已发货但没时间」说明有别的路径改了状态，"
                        + "自动确认收货会因此永远算不到它。",
                "订单管理 → 按状态筛已发货",
                """
                SELECT COUNT(*) FROM oms_order
                WHERE deleted = 0 AND status IN (2,3) AND ship_time IS NULL
                """,
                """
                SELECT id, order_no, status, created_at
                FROM oms_order
                WHERE deleted = 0 AND status IN (2,3) AND ship_time IS NULL
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("ORDER_TIMEOUT_LEAK", "超时订单未被关闭", DOMAIN_ORDER, SEVERITY_MEDIUM,
                "待支付订单超过「关单阈值 × 倍数」还活着，说明关单任务连续几轮没扫到它（任务停摆或阈值被改大）；"
                        + "这些单会一直占着库存与积分冻结。",
                "订单管理 → 筛「待支付」",
                """
                SELECT COUNT(*) FROM oms_order
                WHERE deleted = 0 AND status = 0
                  AND created_at < TIMESTAMPADD(MINUTE, -#{timeoutMinutes}, NOW())
                """,
                """
                SELECT id, order_no, total_amount, points_used, created_at
                FROM oms_order
                WHERE deleted = 0 AND status = 0
                  AND created_at < TIMESTAMPADD(MINUTE, -#{timeoutMinutes}, NOW())
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("PACKAGE_OVER_SHIP", "包裹累计发件超过明细件数", DOMAIN_ORDER, SEVERITY_HIGH,
                "同一订单明细的包裹累计件数不得超过该明细件数（M20 的超发校验）；"
                        + "超了意味着多发了货，库存也少扣了。",
                "订单管理 → 订单详情看包裹",
                """
                SELECT COUNT(*) FROM (
                    SELECT pi.order_item_id
                    FROM oms_order_package_item pi
                    JOIN oms_order_item oi ON oi.id = pi.order_item_id AND oi.deleted = 0
                    WHERE pi.deleted = 0
                    GROUP BY pi.order_item_id, oi.quantity
                    HAVING SUM(pi.quantity) > oi.quantity
                ) t
                """,
                """
                SELECT pi.order_id, pi.order_item_id, SUM(pi.quantity) AS shipped, oi.quantity AS ordered
                FROM oms_order_package_item pi
                JOIN oms_order_item oi ON oi.id = pi.order_item_id AND oi.deleted = 0
                WHERE pi.deleted = 0
                GROUP BY pi.order_id, pi.order_item_id, oi.quantity
                HAVING shipped > ordered
                ORDER BY pi.order_item_id DESC LIMIT 5
                """));

        add(new Check("REPLENISH_QTY_MISMATCH", "补货单到货三数不平", DOMAIN_PURCHASE, SEVERITY_MEDIUM,
                "arrived_qty = received_qty + rejected_qty（到货含拒收）是 M58 的硬不变量；"
                        + "不平说明到货登记与入库/拒收没在同一条 UPDATE 里写。",
                "补货单 → 详情看到货与质检",
                """
                SELECT COUNT(*) FROM pms_replenish_order_item
                WHERE deleted = 0
                  AND COALESCE(arrived_qty, 0) <> COALESCE(received_qty, 0) + COALESCE(rejected_qty, 0)
                """,
                """
                SELECT id, order_id, sku_no, arrived_qty, received_qty, rejected_qty,
                       COALESCE(arrived_qty, 0) - COALESCE(received_qty, 0) - COALESCE(rejected_qty, 0) AS gap
                FROM pms_replenish_order_item
                WHERE deleted = 0
                  AND COALESCE(arrived_qty, 0) <> COALESCE(received_qty, 0) + COALESCE(rejected_qty, 0)
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("PREPAY_OVER_USED", "预付款超额冲抵或退回", DOMAIN_FINANCE, SEVERITY_HIGH,
                "used_amount + refunded_amount ≤ amount：冲抵与退回都从同一笔预付里扣，"
                        + "超了等于同一笔钱被花了两次。",
                "预付账款 → 打开该预付单看冲抵/退回记录",
                """
                SELECT COUNT(*) FROM pms_prepayment
                WHERE deleted = 0 AND used_amount + refunded_amount > amount
                """,
                """
                SELECT id, prepay_no, supplier_name, amount, used_amount, refunded_amount,
                       used_amount + refunded_amount - amount AS overflow
                FROM pms_prepayment
                WHERE deleted = 0 AND used_amount + refunded_amount > amount
                ORDER BY id DESC LIMIT 5
                """));

        add(new Check("IDEMPOTENCY_STUCK", "幂等占位卡死未释放", DOMAIN_SYSTEM, SEVERITY_LOW,
                "幂等键占位（status=0）应在一次请求内结束；长时间停在 0 说明那一次请求中途崩了，"
                        + "同键重试会一直 409，客户端只能换键。",
                "任务台账 / 应用日志查当时异常",
                """
                SELECT COUNT(*) FROM sys_idempotency
                WHERE deleted = 0 AND status = 0
                  AND created_at < TIMESTAMPADD(MINUTE, -#{stuckMinutes}, NOW())
                """,
                """
                SELECT id, idem_key, method, path, created_at
                FROM sys_idempotency
                WHERE deleted = 0 AND status = 0
                  AND created_at < TIMESTAMPADD(MINUTE, -#{stuckMinutes}, NOW())
                ORDER BY id DESC LIMIT 5
                """));
    }

    private ConsistencyChecks() {
    }

    private static void add(Check check) {
        if (CHECKS.put(check.code(), check) != null) {
            throw new IllegalStateException("检查项编码重复：" + check.code());
        }
    }

    /** 全部检查项（固定顺序，页面与文档同序）。 */
    public static List<Check> all() {
        return List.copyOf(CHECKS.values());
    }

    /** 按编码取；未知返回 {@code null}。 */
    public static Check of(String code) {
        return code == null ? null : CHECKS.get(code);
    }

    /** 计数 SQL；未知编码给一条恒 0 的兜底（service 已先校验，正常走不到）。 */
    public static String countSqlOf(String code) {
        Check check = of(code);
        return check == null ? "SELECT 0" : check.countSql();
    }

    /** 样本 SQL；未知编码给空结果。 */
    public static String sampleSqlOf(String code) {
        Check check = of(code);
        return check == null ? "SELECT NULL WHERE 1 = 0" : check.sampleSql();
    }

    /** 领域分组的中文名。 */
    public static String domainLabel(String domain) {
        return switch (domain) {
            case DOMAIN_ORDER -> "订单与售后";
            case DOMAIN_STOCK -> "库存";
            case DOMAIN_POINT -> "积分与券";
            case DOMAIN_MKT -> "营销";
            case DOMAIN_PURCHASE -> "采购";
            case DOMAIN_FINANCE -> "财务";
            case DOMAIN_SYSTEM -> "系统";
            default -> domain;
        };
    }

    /** 级别中文名。 */
    public static String severityLabel(int severity) {
        return switch (severity) {
            case SEVERITY_HIGH -> "高";
            case SEVERITY_MEDIUM -> "中";
            case SEVERITY_LOW -> "低";
            default -> String.valueOf(severity);
        };
    }
}
