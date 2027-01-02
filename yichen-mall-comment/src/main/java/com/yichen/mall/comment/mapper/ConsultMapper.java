package com.yichen.mall.comment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.comment.entity.Consult;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 商品咨询 Mapper（M94）。
 *
 * <p>两个写动作都走条件 UPDATE：状态判定与内容写入在同一条语句里完成，
 * 并发下不会出现「状态已经是 1、回复内容还是空」的中间态。
 */
public interface ConsultMapper extends BaseMapper<Consult> {

    /**
     * 回复：只接受待回复（{@code status = 0}），回复内容 / 时间 / 回复人一次写入。
     *
     * @return 影响行数；0 表示不是待回复（或并发被别人抢先回复），调用方回查现值决定幂等还是报错
     */
    @Update("UPDATE pms_consult SET status = 1, reply_content = #{content}, "
            + "replied_at = #{repliedAt}, replied_by = #{repliedBy}, updated_at = #{repliedAt} "
            + "WHERE id = #{id} AND deleted = 0 AND status = 0")
    int reply(@Param("id") Long id,
              @Param("content") String content,
              @Param("repliedAt") LocalDateTime repliedAt,
              @Param("repliedBy") String repliedBy);

    /**
     * 关闭：待回复与已回复都可以关，已关闭的再关返回 0 行（服务层按幂等处理）。
     */
    @Update("UPDATE pms_consult SET status = 2, closed_at = #{closedAt}, updated_at = #{closedAt} "
            + "WHERE id = #{id} AND deleted = 0 AND status IN (0, 1)")
    int close(@Param("id") Long id, @Param("closedAt") LocalDateTime closedAt);

    /**
     * 管理端区间汇总：总 / 待回复 / 已回复 / 已关闭 + 已回复的时长之和与条数。
     *
     * <p>时长现算（{@code TIMESTAMPDIFF(MINUTE, created_at, replied_at)}），不落冗余列：
     * 回复时间只有一次、不会被改，现算与存列等价，少一列就少一处会不同步的事实。
     * 四个计数都必须自带 {@code COALESCE}——空集时 MySQL 返回 NULL，映射到基本类型会抛
     * ReflectionException（M68 的坑）。
     */
    @Select("SELECT COUNT(*) AS total, "
            + "COALESCE(SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END), 0) AS pending, "
            + "COALESCE(SUM(CASE WHEN status = 1 THEN 1 ELSE 0 END), 0) AS replied, "
            + "COALESCE(SUM(CASE WHEN status = 2 THEN 1 ELSE 0 END), 0) AS closed, "
            + "COALESCE(SUM(CASE WHEN replied_at IS NOT NULL "
            + "THEN TIMESTAMPDIFF(MINUTE, created_at, replied_at) ELSE 0 END), 0) AS reply_minutes "
            + "FROM pms_consult WHERE deleted = 0 AND created_at >= #{since}")
    Map<String, Object> selectSummary(@Param("since") LocalDateTime since);

    /**
     * 同一会员对同一商品的待回复条数（提问前的频率限制）。
     */
    @Select("SELECT COUNT(*) FROM pms_consult "
            + "WHERE deleted = 0 AND member_id = #{memberId} AND spu_id = #{spuId} AND status = 0")
    long countPending(@Param("memberId") Long memberId, @Param("spuId") Long spuId);

    /**
     * 待回复咨询数（看板 / 台账徽标用，与评价的 countPendingReply 同形）。
     */
    @Select("SELECT COUNT(*) FROM pms_consult WHERE deleted = 0 AND status = 0")
    long countPendingAll();

    /**
     * 某商品的已回复数（详情页「问大家（N）」快速计数，避免为拿 total 拉一页数据）。
     */
    @Select("SELECT COUNT(*) FROM pms_consult WHERE deleted = 0 AND spu_id = #{spuId} AND status = 1")
    long countRepliedOfSpu(@Param("spuId") Long spuId);
}
