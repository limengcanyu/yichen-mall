package com.yichen.mall.framework.idempotency.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.framework.idempotency.entity.IdempotencyRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 幂等键 Mapper（M90）。
 *
 * <p><b>删除必须走下面两个 {@code @Delete} 注解方法，禁止用 {@code delete(wrapper)}</b>：全局
 * {@code mybatis-plus.global-config.db-config.logic-delete-field=deleted} 会把 {@code delete(wrapper)}
 * 改写成 {@code UPDATE ... SET deleted = 1}，行留在表里、{@code status} 仍是 0，而 {@code selectOne}
 * 又会自动补 {@code deleted = 0} 条件——于是出现「插入撞唯一键、回查却查不到」的死结（M90 首跑踩到）。
 * 本表按设计**不做逻辑删除**，物理删只有这一处。
 */
@Mapper
public interface IdempotencyMapper extends BaseMapper<IdempotencyRecord> {

    /** 物理删同键的过期行，让过期键可以重新占用。 */
    @Delete("DELETE FROM sys_idempotency WHERE key_hash = #{keyHash} AND expire_at <= #{now}")
    int deleteExpired(@Param("keyHash") String keyHash, @Param("now") LocalDateTime now);

    /** 物理删本次占位（仅限进行中），不碰已完成行。 */
    @Delete("DELETE FROM sys_idempotency WHERE id = #{id} AND status = 0")
    int deleteInFlight(@Param("id") long id);
}
