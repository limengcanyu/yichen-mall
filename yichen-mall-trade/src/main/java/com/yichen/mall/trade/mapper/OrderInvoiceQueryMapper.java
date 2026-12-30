package com.yichen.mall.trade.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 订单开票的只读聚合（M78）。
 *
 * <p>只放「一次查询算不完就得多轮 SQL」的东西：KPI 五数一条语句。
 * 台账与详情都是单表条件查询，留在 Service 用 wrapper 表达。
 *
 * <p>注解 SQL 不带 {@code <script>}，比较符必须裸写（{@code >=} / {@code <}）；
 * 每张表都由租户插件自动追加 {@code tenant_id}，这里**不手写**租户条件——
 * 但逻辑删除条件不在插件里，必须自己写 {@code deleted = 0}。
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
}
