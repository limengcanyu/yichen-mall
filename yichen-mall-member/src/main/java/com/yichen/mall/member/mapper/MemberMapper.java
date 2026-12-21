package com.yichen.mall.member.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.member.entity.Member;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 买家会员 Mapper。
 */
public interface MemberMapper extends BaseMapper<Member> {

    /** 区间新增会员数（看板 KPI）。 */
    @Select("SELECT COUNT(*) FROM ums_member "
            + "WHERE deleted = 0 AND created_at >= #{start} AND created_at < #{end}")
    long countCreatedBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /**
     * 管理端会员列表总数（M32）：成长值与积分来自 {@code ums_point_account} 左连接，
     * 没有账户行（从未消费）按 0 参与筛选。
     *
     * <p>{@code growthMin/growthMax} 是等级区间的左闭右开边界，为空表示不限。
     */
    @Select("<script>SELECT COUNT(*) FROM ums_member m "
            + "LEFT JOIN ums_point_account a ON a.member_id = m.id AND a.deleted = 0 "
            + "WHERE m.deleted = 0 "
            + "<if test='keyword != null'> AND (m.phone LIKE CONCAT('%', #{keyword}, '%') "
            + "OR m.nickname LIKE CONCAT('%', #{keyword}, '%'))</if> "
            + "<if test='growthMin != null'> AND COALESCE(a.growth, 0) &gt;= #{growthMin}</if> "
            + "<if test='growthMax != null'> AND COALESCE(a.growth, 0) &lt; #{growthMax}</if>"
            + "</script>")
    long countMembers(@Param("keyword") String keyword, @Param("growthMin") Long growthMin,
                      @Param("growthMax") Long growthMax);

    /** 管理端会员列表（M32）：按注册时间倒序，分页由调用方算 offset。 */
    @Select("<script>SELECT m.id, m.phone, m.nickname, m.avatar, m.gender, m.status, "
            + "m.created_at AS createdAt, COALESCE(a.points, 0) AS points, "
            + "COALESCE(a.locked_points, 0) AS lockedPoints, COALESCE(a.growth, 0) AS growth "
            + "FROM ums_member m LEFT JOIN ums_point_account a ON a.member_id = m.id AND a.deleted = 0 "
            + "WHERE m.deleted = 0 "
            + "<if test='keyword != null'> AND (m.phone LIKE CONCAT('%', #{keyword}, '%') "
            + "OR m.nickname LIKE CONCAT('%', #{keyword}, '%'))</if> "
            + "<if test='growthMin != null'> AND COALESCE(a.growth, 0) &gt;= #{growthMin}</if> "
            + "<if test='growthMax != null'> AND COALESCE(a.growth, 0) &lt; #{growthMax}</if> "
            + "ORDER BY m.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<Map<String, Object>> pageMembers(@Param("keyword") String keyword, @Param("growthMin") Long growthMin,
                                          @Param("growthMax") Long growthMax,
                                          @Param("limit") long limit, @Param("offset") long offset);
}
