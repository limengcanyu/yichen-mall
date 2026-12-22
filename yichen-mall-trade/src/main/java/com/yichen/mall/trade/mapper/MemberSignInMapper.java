package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.MemberSignIn;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

/**
 * 会员签到记录 Mapper（M34）。
 *
 * <p>没有「当天是否签过」的预查询：判断与写入都交给唯一键，避免并发穿透。
 * 这里的查询只服务于展示（今天/昨天的一条、月度日期、累计天数、全店今日人数）。
 */
public interface MemberSignInMapper extends BaseMapper<MemberSignIn> {

    /** 取某会员某天的签到记录（今天 / 昨天各一次）。 */
    @Select("SELECT * FROM ums_member_sign_in WHERE member_id = #{memberId} AND sign_date = #{date} AND deleted = 0")
    MemberSignIn selectByDate(@Param("memberId") Long memberId, @Param("date") LocalDate date);

    /** 累计签到天数。 */
    @Select("SELECT COUNT(*) FROM ums_member_sign_in WHERE member_id = #{memberId} AND deleted = 0")
    long countByMember(@Param("memberId") Long memberId);

    /** 某人某段日期内的签到日（含首尾），按日期升序。 */
    @Select("SELECT sign_date FROM ums_member_sign_in "
            + "WHERE member_id = #{memberId} AND sign_date BETWEEN #{from} AND #{to} AND deleted = 0 "
            + "ORDER BY sign_date")
    List<LocalDate> selectDates(@Param("memberId") Long memberId, @Param("from") LocalDate from,
                                @Param("to") LocalDate to);

    /** 全店某天签到人数（管理端规则卡上的运营数字）。 */
    @Select("SELECT COUNT(*) FROM ums_member_sign_in WHERE sign_date = #{date} AND deleted = 0")
    long countByDate(@Param("date") LocalDate date);

    /** 积分发放失败时把快照收敛为 0，保持「记录里的数 = 真实到账的数」。 */
    @Update("UPDATE ums_member_sign_in SET reward_points = 0 WHERE id = #{id}")
    int clearRewardPoints(@Param("id") Long id);
}
