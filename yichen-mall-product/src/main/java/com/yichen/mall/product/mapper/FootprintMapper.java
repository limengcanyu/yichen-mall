package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.Footprint;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 商品浏览足迹 Mapper。
 */
public interface FootprintMapper extends BaseMapper<Footprint> {

    /**
     * 记录一次浏览：命中唯一键则刷新时间并累加次数，否则插入新行。
     *
     * <p>唯一键是 {@code (user_id, spu_id, deleted)}，所以「清空后再访问」会插入新行，
     * 这里不能用 {@code deleted = 0} 覆盖老行，否则会撞上已存在的有效行。
     *
     * @return 1 插入；2 更新（MySQL 语义）
     */
    @Insert("INSERT INTO pms_footprint (user_id, spu_id, viewed_at, view_count, tenant_id, deleted) "
            + "VALUES (#{userId}, #{spuId}, NOW(), 1, #{tenantId}, 0) "
            + "ON DUPLICATE KEY UPDATE viewed_at = NOW(), view_count = view_count + 1")
    int upsert(@Param("userId") Long userId, @Param("spuId") Long spuId, @Param("tenantId") Long tenantId);

    /** 区间浏览人数（按会员去重，看板 KPI）。 */
    @Select("SELECT COUNT(DISTINCT user_id) FROM pms_footprint "
            + "WHERE deleted = 0 AND viewed_at >= #{start} AND viewed_at < #{end}")
    long countDistinctUsersBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /**
     * 写时裁剪：每个会员只保留最近 {@code keep} 条足迹，多出来的逻辑删除。
     *
     * <p>MySQL 不允许 DELETE 子查询直接引用同表，这里用派生表包一层；按 viewed_at 倒序、id 倒序兜底。
     *
     * @return 被裁掉的条数
     */
    @Update("UPDATE pms_footprint SET deleted = 1 "
            + "WHERE user_id = #{userId} AND deleted = 0 AND id NOT IN ("
            + "  SELECT id FROM ("
            + "    SELECT id FROM pms_footprint WHERE user_id = #{userId} AND deleted = 0 "
            + "    ORDER BY viewed_at DESC, id DESC LIMIT #{keep}"
            + "  ) keep_rows)")
    int trim(@Param("userId") Long userId, @Param("keep") Integer keep);

    /** 清空足迹：只删自己的有效行。 */
    @Update("UPDATE pms_footprint SET deleted = 1 WHERE user_id = #{userId} AND deleted = 0")
    int clear(@Param("userId") Long userId);
}
