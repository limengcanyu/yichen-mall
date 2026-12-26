package com.yichen.mall.rfm.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 会员 RFM 分层（M67）的查询行类型。
 *
 * <p>record 走<b>位置映射</b>（不认 {@code AS} 别名），构造器参数顺序必须与 SQL 列顺序一致，
 * 同 {@code InventoryTurnoverRows} / {@code OrderItemExportRow}。
 *
 * <p>窗口聚合只认「净额 &gt; 0」的订单——全退款单（{@code pay_amount = refunded_amount}）既不算一次
 * 购买也不贡献金额，这是 F / M 的唯一判定口径（不用状态白名单，见设计文档 §4.2）。
 */
public final class MemberRfmRows {

    private MemberRfmRows() {
    }

    /** 窗口内按会员聚合的有效购买：无购买的会员不出行，由服务层归入「本期未消费」。 */
    public record MemberOrderAgg(
            Long userId,
            Long orderCount,
            BigDecimal netAmount,
            LocalDateTime lastPayTime) {
    }

    /** 会员主档 + 成长值（无积分账户行按 0，即「普通会员」）。 */
    public record MemberRow(
            Long id,
            String phone,
            String nickname,
            Integer status,
            LocalDateTime createdAt,
            Long growth) {
    }

    /** 单会员逐月净额：空月不出行，由服务层按 0 补齐成恒定点集。 */
    public record MonthAmount(
            String monthKey,
            BigDecimal netAmount) {
    }

    /** 单会员最近订单（<b>含已退款单</b>，让运营看到退款事实，不做净额过滤）。 */
    public record OrderRow(
            String orderNo,
            LocalDateTime payTime,
            BigDecimal payAmount,
            BigDecimal refundedAmount,
            Integer status) {
    }
}
