package com.yichen.mall.comment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.comment.entity.Comment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 商品评价 Mapper。
 */
public interface CommentMapper extends BaseMapper<Comment> {

    /**
     * 店铺级汇总（M27）：一次聚合算出总数、显示/隐藏、已回复/待回复、有图、评分合计、好评数、
     * 星级分布与近 7 天新增。
     *
     * <p>口径：待回复 = 显示中且 {@code reply IS NULL OR reply = ''}（历史两种写法都有）；
     * 有图与近 7 天新增含隐藏；星级与均分只算显示中。别名统一下划线，服务层按字符串取值。
     */
    @Select("SELECT COUNT(*) AS total, "
            + "COALESCE(SUM(CASE WHEN status = 1 THEN 1 ELSE 0 END), 0) AS visible, "
            + "COALESCE(SUM(CASE WHEN status = 2 THEN 1 ELSE 0 END), 0) AS hidden, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND reply IS NOT NULL AND reply <> '' THEN 1 ELSE 0 END), 0) "
            + "AS replied, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND (reply IS NULL OR reply = '') THEN 1 ELSE 0 END), 0) "
            + "AS pending_reply, "
            + "COALESCE(SUM(CASE WHEN images IS NOT NULL AND images <> '' THEN 1 ELSE 0 END), 0) AS with_image, "
            + "COALESCE(SUM(CASE WHEN status = 1 THEN score ELSE 0 END), 0) AS score_sum, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND score >= 4 THEN 1 ELSE 0 END), 0) AS positive, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND score = 5 THEN 1 ELSE 0 END), 0) AS star5, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND score = 4 THEN 1 ELSE 0 END), 0) AS star4, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND score = 3 THEN 1 ELSE 0 END), 0) AS star3, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND score = 2 THEN 1 ELSE 0 END), 0) AS star2, "
            + "COALESCE(SUM(CASE WHEN status = 1 AND score = 1 THEN 1 ELSE 0 END), 0) AS star1, "
            + "COALESCE(SUM(CASE WHEN created_at >= #{since} THEN 1 ELSE 0 END), 0) AS last7 "
            + "FROM pms_comment WHERE deleted = 0")
    Map<String, Object> selectShopSummary(@Param("since") LocalDateTime since);

    /**
     * 待回复评价数（显示中且回复为空），看板待办用。
     */
    @Select("SELECT COUNT(*) FROM pms_comment "
            + "WHERE deleted = 0 AND status = 1 AND (reply IS NULL OR reply = '')")
    long countPendingReply();
}
