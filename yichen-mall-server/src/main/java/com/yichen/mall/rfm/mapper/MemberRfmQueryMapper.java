package com.yichen.mall.rfm.mapper;

import com.yichen.mall.rfm.dto.MemberRfmRows;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会员 RFM 分层的只读查询（M67）。
 *
 * <p><b>零 UPDATE、零 DDL</b>：所有数字从 {@code oms_order}（净额与支付时间）与 {@code ums_member}
 * （主档）现算，不落分群表、不加索引（走 M26 建的 {@code idx_pay_time}）。
 *
 * <p>租户条件一律由 {@code TenantLineInnerInterceptor} 追加（M43 R1），<b>禁止在这里手写 tenant 条件</b>。
 *
 * <p>注解 SQL 未包 {@code <script>} 时不必写 {@code &lt;} 转义（不经过 XML 解析），直接写字面
 * {@code <} / {@code >=} 即可（M63 的踩坑记录）。
 */
public interface MemberRfmQueryMapper {

    /**
     * 窗口内按会员聚合：只含净额 &gt; 0 的已支付订单。
     *
     * <p>{@code pay_time IS NOT NULL} 天然排除取消 / 超时单（它们的支付时间为空）；
     * 全退款单净额为 0 被条件排除，部分退款按净额计入。
     */
    @Select("SELECT user_id, COUNT(*) AS order_count, "
            + "SUM(pay_amount - COALESCE(refunded_amount, 0)) AS net_amount, "
            + "MAX(pay_time) AS last_pay_time "
            + "FROM oms_order "
            + "WHERE deleted = 0 AND pay_time IS NOT NULL "
            + "AND pay_time >= #{start} AND pay_time < #{end} "
            + "AND (pay_amount - COALESCE(refunded_amount, 0)) > 0 "
            + "GROUP BY user_id")
    List<MemberRfmRows.MemberOrderAgg> orderAggBetween(@Param("start") LocalDateTime start,
                                                       @Param("end") LocalDateTime end);

    /** 全量会员主档 + 成长值：一次查完在内存里与聚合对齐，不做逐会员 N+1。 */
    @Select("SELECT m.id, m.phone, m.nickname, m.status, m.created_at, COALESCE(a.growth, 0) "
            + "FROM ums_member m "
            + "LEFT JOIN ums_point_account a ON a.member_id = m.id AND a.deleted = 0 "
            + "WHERE m.deleted = 0")
    List<MemberRfmRows.MemberRow> members();

    /** 单个会员主档 + 成长值；已逻辑删除 / 不存在返回 {@code null}。 */
    @Select("SELECT m.id, m.phone, m.nickname, m.status, m.created_at, COALESCE(a.growth, 0) "
            + "FROM ums_member m "
            + "LEFT JOIN ums_point_account a ON a.member_id = m.id AND a.deleted = 0 "
            + "WHERE m.deleted = 0 AND m.id = #{id}")
    MemberRfmRows.MemberRow memberOf(@Param("id") Long id);

    /**
     * 单会员逐月净额：按 {@code LEFT(pay_time, 7)} 分桶。
     *
     * <p>不用 {@code DATE_FORMAT(..., '%Y-%m')}——M63 实测会被租户插件判 500，且 {@code month}
     * 是 MySQL 关键字；这里列名固定 {@code month_key}，record 走位置映射。
     */
    @Select("SELECT LEFT(pay_time, 7), SUM(pay_amount - COALESCE(refunded_amount, 0)) "
            + "FROM oms_order "
            + "WHERE deleted = 0 AND user_id = #{userId} "
            + "AND pay_time >= #{start} AND pay_time < #{end} "
            + "AND (pay_amount - COALESCE(refunded_amount, 0)) > 0 "
            + "GROUP BY LEFT(pay_time, 7)")
    List<MemberRfmRows.MonthAmount> monthAmountBetween(@Param("userId") Long userId,
                                                       @Param("start") LocalDateTime start,
                                                       @Param("end") LocalDateTime end);

    /** 单会员最近订单（含已退款单），按支付时间倒序、同时间按 id 倒序。 */
    @Select("SELECT order_no, pay_time, pay_amount, refunded_amount, status "
            + "FROM oms_order "
            + "WHERE deleted = 0 AND user_id = #{userId} AND pay_time IS NOT NULL "
            + "ORDER BY pay_time DESC, id DESC LIMIT #{limit}")
    List<MemberRfmRows.OrderRow> recentOrders(@Param("userId") Long userId, @Param("limit") int limit);
}
