package com.yichen.mall.replenish.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 账户流水行（M72 起、M73 扩为三来源）。
 *
 * <p>三个来源共用一行结构：{@code source} 1 回款 / 2 采购付款 / 3 费用；
 * {@code method} 是来源内的分类码（付款方式 / 费用科目，回款为 null，渠道看 {@code channel}）；
 * {@code direction} 1 流入 / 2 流出。<b>含已撤销行</b>——撤销也要在流水里，否则账面差额查不出原因。
 *
 * <p>{@link #UNION_SQL} 是列表与计数共用的唯一一份三支合并语句（改口径只改这里），
 * 外层再套区间 / 来源过滤与分页。列顺序必须与 {@code selectFlows} 的映射一致。
 */
public record AccountFlowRow(
        Integer source,
        Long refId,
        String refNo,
        LocalDateTime occurredAt,
        Integer direction,
        BigDecimal amount,
        Long partyId,
        String partyName,
        Integer method,
        String channel,
        Integer status,
        LocalDateTime voidedAt,
        String voidReason,
        String accountName,
        String remark,
        Long itemCount) {

    public static final int SOURCE_RECEIPT = 1;
    public static final int SOURCE_PAYMENT = 2;
    public static final int SOURCE_EXPENSE = 3;

    public static final int DIRECTION_IN = 1;
    public static final int DIRECTION_OUT = 2;

    /**
     * 三来源合并（不含区间过滤与排序，外层套 {@code SELECT * FROM (...) t WHERE ...}）。
     *
     * <p>回款金额同样走 {@code GREATEST(amount − refunded_amount, 0)}，与余额口径同一算式；
     * 付款的 {@code item_count} 是冲销的到货单数，其余来源恒 0。
     */
    public static final String UNION_SQL = """
            SELECT 1 AS source, r.id AS ref_id, r.pay_no AS ref_no, r.pay_time AS occurred_at,
                   1 AS direction,
                   GREATEST(r.amount - COALESCE(o.refunded_amount, 0), 0) AS amount,
                   r.order_id AS party_id, r.order_no AS party_name, NULL AS method,
                   r.channel AS channel, 0 AS status, NULL AS voided_at, NULL AS void_reason,
                   r.account_name AS account_name, CONCAT('订单回款 ', r.order_no) AS remark,
                   0 AS item_count
            FROM oms_pay_record r
            LEFT JOIN oms_order o ON o.id = r.order_id AND o.deleted = 0
            WHERE r.deleted = 0 AND r.status = 1 AND r.account_id = #{accountId}
            UNION ALL
            SELECT 2 AS source, pm.id AS ref_id, pm.payment_no AS ref_no, pm.paid_at AS occurred_at,
                   2 AS direction, pm.amount AS amount,
                   pm.supplier_id AS party_id, pm.supplier_name AS party_name, pm.method AS method,
                   NULL AS channel, pm.status AS status, pm.voided_at AS voided_at,
                   pm.void_reason AS void_reason, pm.account_name AS account_name,
                   pm.remark AS remark,
                   (SELECT COUNT(*) FROM pms_payment_item i
                    WHERE i.payment_id = pm.id AND i.deleted = 0) AS item_count
            FROM pms_payment pm
            WHERE pm.deleted = 0 AND pm.account_id = #{accountId}
            UNION ALL
            SELECT 3 AS source, ex.id AS ref_id, ex.expense_no AS ref_no,
                   CAST(ex.expense_date AS DATETIME) AS occurred_at,
                   2 AS direction, ex.amount AS amount,
                   NULL AS party_id, ex.handler AS party_name, ex.category AS method,
                   NULL AS channel, ex.status AS status, ex.voided_at AS voided_at,
                   ex.void_reason AS void_reason, ex.account_name AS account_name,
                   ex.remark AS remark, 0 AS item_count
            FROM pms_expense ex
            WHERE ex.deleted = 0 AND ex.account_id = #{accountId}
            """;
}
