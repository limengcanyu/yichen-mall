package com.yichen.mall.member.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.member.entity.Member;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 买家会员 Mapper。
 */
public interface MemberMapper extends BaseMapper<Member> {

    /** 区间新增会员数（看板 KPI）。 */
    @Select("SELECT COUNT(*) FROM ums_member "
            + "WHERE deleted = 0 AND created_at >= #{start} AND created_at < #{end}")
    long countCreatedBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
