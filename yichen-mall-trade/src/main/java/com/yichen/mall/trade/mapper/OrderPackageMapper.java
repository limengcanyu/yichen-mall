package com.yichen.mall.trade.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.trade.entity.OrderPackage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 订单包裹 Mapper：包裹只增不改，查询走订单详情聚合。
 */
public interface OrderPackageMapper extends BaseMapper<OrderPackage> {

    /**
     * 记录一次轨迹同步时间（懒同步的节流依据，只更新这一列，不整行覆盖）。
     *
     * @return 1 命中；0 包裹不存在或已删除
     */
    @Update("UPDATE oms_order_package SET trace_synced_at = #{syncedAt}, updated_at = NOW() "
            + "WHERE id = #{packageId} AND deleted = 0")
    int touchTraceSyncedAt(@Param("packageId") Long packageId, @Param("syncedAt") LocalDateTime syncedAt);
}
