package com.yichen.mall.trade.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 订单开票的只读聚合（M78 / M81）。
 *
 * <p>只放「一次查询算不完就得多轮 SQL」的东西：KPI、批量红冲累计、待红冲张数、区间红冲额。
 * 台账与详情都是单表条件查询，留在 Service 用 wrapper 表达。
 *
 * <p>注解 SQL 不带 {@code <script>} 时比较符必须裸写（{@code >=} / {@code <}）；
 * 每张表都由租户插件自动追加 {@code tenant_id}（含 JOIN 与相关子查询，M43 实测），
 * 这里**不手写**租户条件——但逻辑删除条件不在插件里，必须自己写 {@code deleted = 0}。
 */
@Mapper
public interface OrderInvoiceQueryMapper {

    /** KPI：待开票看全量，已开票 / 已驳回只算 {@code [from, to)}。 */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END), 0) AS pending_count,
                   COALESCE(SUM(CASE WHEN status = 0 THEN amount ELSE 0 END), 0.00) AS pending_amount,
                   COALESCE(SUM(CASE WHEN status = 1 AND created_at >= #{from} AND created_at < #{to}
                                     THEN 1 ELSE 0 END), 0) AS issued_count,
                   COALESCE(SUM(CASE WHEN status = 1 AND created_at >= #{from} AND created_at < #{to}
                                     THEN amount ELSE 0 END), 0.00) AS issued_amount,
                   COALESCE(SUM(CASE WHEN status = 2 AND created_at >= #{from} AND created_at < #{to}
                                     THEN 1 ELSE 0 END), 0) AS rejected_count
            FROM oms_order_invoice
            WHERE deleted = 0
            """)
    OrderInvoiceSummaryRow summary(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /**
     * 当前页每张票的已红冲累计（M81）：一次 {@code IN} 装配，不给每行一次单查。
     *
     * <p>{@code SUM} 必须 {@code COALESCE} 到 {@code 0.00}：M68/M77/M80 都踩过空集 {@code NULL}
     * 映射失败的坑，金额列也不例外（这里映射的是 {@code BigDecimal}，仍统一兜底）。
     */
    @Select("""
            <script>
            SELECT invoice_id, COALESCE(SUM(amount), 0.00) AS red_total, COUNT(*) AS red_count
            FROM oms_order_invoice_red
            WHERE deleted = 0
              AND invoice_id IN
              <foreach collection="invoiceIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            GROUP BY invoice_id
            </script>
            """)
    List<OrderInvoiceRedRow> selectRedTotals(@Param("invoiceIds") Collection<Long> invoiceIds);

    /**
     * 待红冲张数（M81）：已开票、且「退了多少 − 已冲多少」还有余额的票。
     *
     * <p>算式与 Java 侧 {@code OrderInvoiceViews.redCapOf} 一一对应
     * （{@code LEAST(票面, 退款合计) − 已红冲}），改一边必须改另一边——KPI 与台账行不许两个口径。
     */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN
                       LEAST(i.amount, COALESCE(o.refunded_amount, 0) + COALESCE(o.refunded_freight, 0))
                       - (SELECT COALESCE(SUM(r.amount), 0.00) FROM oms_order_invoice_red r
                          WHERE r.deleted = 0 AND r.invoice_id = i.id) > 0
                       THEN 1 ELSE 0 END), 0) AS pending_red_count
            FROM oms_order_invoice i
            JOIN oms_order o ON o.id = i.order_id AND o.deleted = 0
            WHERE i.deleted = 0 AND i.status = 1
            """)
    long countPendingRed();

    /** 区间红冲额（M81）：按红冲日期归集，两端都可空。 */
    @Select("""
            <script>
            SELECT COALESCE(SUM(amount), 0.00)
            FROM oms_order_invoice_red
            WHERE deleted = 0
              <if test="from != null"> AND red_date &gt;= #{from}</if>
              <if test="to != null"> AND red_date &lt; #{to}</if>
            </script>
            """)
    BigDecimal sumRedAmount(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
