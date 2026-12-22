package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.ReturnTrace;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 退货物流轨迹 Mapper（M38）。
 */
@Mapper
public interface ReturnTraceMapper extends BaseMapper<ReturnTrace> {

    /**
     * 幂等写入一个节点：命中唯一键 {@code (refund_id, node_time, status_code)} 时忽略，
     * 既不会重复落库，也不会覆盖历史文案。
     *
     * @return 1 插入；0 已存在被忽略
     */
    @Insert("INSERT IGNORE INTO oms_return_trace (tenant_id, refund_id, refund_no, node_time, "
            + "status_code, description, location, created_at, deleted) "
            + "VALUES (#{tenantId}, #{refundId}, #{refundNo}, #{nodeTime}, "
            + "#{statusCode}, #{description}, #{location}, NOW(), 0)")
    int insertIgnore(ReturnTrace trace);

    /** 某售后单的节点数（e2e 与排查用）。 */
    @Select("SELECT COUNT(*) FROM oms_return_trace "
            + "WHERE refund_id = #{refundId} AND deleted = 0")
    int countByRefund(@Param("refundId") Long refundId);
}
