package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.PointAccount;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 积分账户 Mapper（M32）。
 *
 * <p>所有余额变动都是带条件的原子 UPDATE，调用方以受影响行数判定成败：
 * 冻结用 {@code locked_points + n <= points}，释放/扣减带下界条件，扣回用 GREATEST 兜底不为负。
 */
public interface PointAccountMapper extends BaseMapper<PointAccount> {

    /** 惰性建账户：首次产生积分或首次抵扣时调用，重复调用无副作用。 */
    @Insert("INSERT IGNORE INTO ums_point_account (tenant_id, member_id, points, locked_points, growth) "
            + "VALUES (0, #{memberId}, 0, 0, 0)")
    int insertIgnore(@Param("memberId") Long memberId);

    @Select("SELECT * FROM ums_point_account WHERE member_id = #{memberId} AND deleted = 0")
    PointAccount selectByMember(@Param("memberId") Long memberId);

    /** 下单冻结：可用积分不足则影响 0 行，调用方必须回滚整单。 */
    @Update("UPDATE ums_point_account SET locked_points = locked_points + #{points} "
            + "WHERE member_id = #{memberId} AND deleted = 0 AND locked_points + #{points} <= points")
    int freeze(@Param("memberId") Long memberId, @Param("points") long points);

    /** 取消/超时释放冻结积分。 */
    @Update("UPDATE ums_point_account SET locked_points = locked_points - #{points} "
            + "WHERE member_id = #{memberId} AND deleted = 0 AND locked_points >= #{points}")
    int release(@Param("memberId") Long memberId, @Param("points") long points);

    /** 支付成功：冻结转正式扣减（一条 SQL 同时改两个字段，避免中间态）。 */
    @Update("UPDATE ums_point_account SET points = points - #{points}, locked_points = locked_points - #{points} "
            + "WHERE member_id = #{memberId} AND deleted = 0 "
            + "AND locked_points >= #{points} AND points >= #{points}")
    int settleDeduct(@Param("memberId") Long memberId, @Param("points") long points);

    /** 发放积分与成长值（支付成功时）。 */
    @Update("UPDATE ums_point_account SET points = points + #{points}, growth = growth + #{growth} "
            + "WHERE member_id = #{memberId} AND deleted = 0")
    int earn(@Param("memberId") Long memberId, @Param("points") long points, @Param("growth") long growth);

    /** 整单退款：扣回本单获得的积分与成长值，余额与成长值都不允许为负。 */
    @Update("UPDATE ums_point_account SET points = GREATEST(points - #{points}, 0), "
            + "growth = GREATEST(growth - #{growth}, 0) "
            + "WHERE member_id = #{memberId} AND deleted = 0")
    int clawback(@Param("memberId") Long memberId, @Param("points") long points, @Param("growth") long growth);

    /** 整单退款：退回本单抵扣掉的积分（与扣回分两步，顺序固定为「先扣回后退回」）。 */
    @Update("UPDATE ums_point_account SET points = points + #{points} "
            + "WHERE member_id = #{memberId} AND deleted = 0")
    int refundBack(@Param("memberId") Long memberId, @Param("points") long points);

    /** 积分兑换扣减（M35）：只扣可用余额，下单冻结的积分不可侵占。 */
    @Update("UPDATE ums_point_account SET points = points - #{points} "
            + "WHERE member_id = #{memberId} AND deleted = 0 "
            + "AND points >= #{points} AND points - locked_points >= #{points}")
    int consume(@Param("memberId") Long memberId, @Param("points") long points);
}
