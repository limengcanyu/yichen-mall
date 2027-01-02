package com.yichen.mall.framework.notice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.framework.notice.entity.Notice;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 站内通知 Mapper（M93）。
 *
 * <p>两个「标已读」写成注解 SQL 而不走 wrapper：希望**一条 UPDATE 同时**带上
 * {@code member_id} 与 {@code read_at IS NULL}，用「影响行数」判断是不是自己第一次读——
 * 换成 {@code update(entity, wrapper)} 就分不清「本来就已读」和「不是我的消息」。
 * {@code deleted = 0} 手写补上（注解 SQL 不会自动带逻辑删条件）；{@code tenant_id} 由租户插件追加。
 */
@Mapper
public interface NoticeMapper extends BaseMapper<Notice> {

    /** 标记一条为已读；只有「本人的、未读的」才会返回 1。 */
    @Update("UPDATE sys_notice SET read_at = #{readAt} "
            + "WHERE id = #{id} AND member_id = #{memberId} AND read_at IS NULL AND deleted = 0")
    int markRead(@Param("id") Long id, @Param("memberId") Long memberId,
                 @Param("readAt") LocalDateTime readAt);

    /** 把本人全部未读标已读，返回本次实际更新条数。 */
    @Update("UPDATE sys_notice SET read_at = #{readAt} "
            + "WHERE member_id = #{memberId} AND read_at IS NULL AND deleted = 0")
    int markAllRead(@Param("memberId") Long memberId, @Param("readAt") LocalDateTime readAt);
}
