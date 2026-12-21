package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.ShipTrace;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 包裹物流轨迹 Mapper。
 */
public interface ShipTraceMapper extends BaseMapper<ShipTrace> {

    /**
     * 幂等写入一个节点：命中唯一键 {@code (package_id, node_time, status_code)} 时忽略，
     * 既不会重复落库，也不会覆盖历史文案。
     *
     * @return 1 插入；0 已存在被忽略
     */
    @Insert("INSERT IGNORE INTO oms_ship_trace (tenant_id, package_id, package_no, node_time, "
            + "status_code, description, location, created_at, deleted) "
            + "VALUES (#{tenantId}, #{packageId}, #{packageNo}, #{nodeTime}, "
            + "#{statusCode}, #{description}, #{location}, NOW(), 0)")
    int insertIgnore(ShipTrace trace);

    /** 某包裹的节点数（e2e 与排查用）。 */
    @Select("SELECT COUNT(*) FROM oms_ship_trace "
            + "WHERE package_id = #{packageId} AND deleted = 0")
    int countByPackage(@Param("packageId") Long packageId);
}
