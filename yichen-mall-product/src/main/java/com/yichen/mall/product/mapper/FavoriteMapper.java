package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.Favorite;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 商品收藏 Mapper。
 */
public interface FavoriteMapper extends BaseMapper<Favorite> {

    /**
     * 取消收藏：只对有效行做逻辑删除，重复取消返回 0。
     *
     * @return 1 取消成功；0 本来就没收藏
     */
    @Update("UPDATE pms_favorite SET deleted = 1 "
            + "WHERE user_id = #{userId} AND spu_id = #{spuId} AND deleted = 0")
    int cancel(@Param("userId") Long userId, @Param("spuId") Long spuId);

    /** 区间新增收藏数（看板 KPI）。 */
    @Select("SELECT COUNT(*) FROM pms_favorite "
            + "WHERE deleted = 0 AND created_at >= #{start} AND created_at < #{end}")
    long countCreatedBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** 当前会员的收藏总数（详情页角标显示）。 */
    @Select("SELECT COUNT(1) FROM pms_favorite "
            + "WHERE user_id = #{userId} AND deleted = 0")
    int countByUser(@Param("userId") Long userId);
}
