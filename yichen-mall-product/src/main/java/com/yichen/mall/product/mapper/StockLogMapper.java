package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.dto.StocktakeGapRows;
import com.yichen.mall.product.entity.StockLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 库存流水 Mapper。
 */
public interface StockLogMapper extends BaseMapper<StockLog> {

    // ------------------------------------------------- M65 盘点点差解释（纯读，两条查询）

    /**
     * 按「SKU × 流水类型」聚合区间内的可用/锁定增量（M65）。
     *
     * <p>一次 IN 查出整单所有 SKU 的分组，不逐行查（500 行明细 × 每行一次 = 500 次往返）。
     *
     * <p>三条口径：
     * <ol>
     *   <li>区间 {@code [from, to)} 左闭右开，锚点是盘点单的 {@code started_at}（账面快照时点）；</li>
     *   <li>{@code change_qty} 与 {@code locked_qty} 分开求和：下单锁定时 {@code change −n / locked +n}，
     *       合并会把同一笔算两遍，恒等式只能用 {@code change_qty}；</li>
     *   <li>行数别名必须 {@code lineCount}（{@code LINES} 是 MySQL 关键字，{@code AS lines} 直接 1064）。</li>
     * </ol>
     *
     * <p>不写租户条件：租户插件会改写语句里的每一张表。手写 {@code deleted = 0} 是必须的——
     * 自定义 {@code @Select} 不走 MyBatis-Plus 的逻辑删除。
     */
    @Select("<script>SELECT sku_id AS skuId, change_type AS logType, COUNT(*) AS lineCount, "
            + "COALESCE(SUM(change_qty), 0) AS qty, COALESCE(SUM(locked_qty), 0) AS lockedQty "
            + "FROM pms_stock_log "
            + "WHERE deleted = 0 AND created_at &gt;= #{from} AND created_at &lt; #{to} "
            + "AND sku_id IN <foreach collection='skuIds' item='skuId' open='(' separator=',' close=')'>#{skuId}</foreach> "
            + "GROUP BY sku_id, change_type</script>")
    List<StocktakeGapRows.GapTypeBucket> gapBuckets(@Param("skuIds") Collection<Long> skuIds,
                                                    @Param("from") LocalDateTime from,
                                                    @Param("to") LocalDateTime to);

    /**
     * 单 SKU 区间内的流水明细（M65）：按时间倒序取最近 {@code limit} 条，服务层再翻成正序。
     *
     * <p>取倒序是因为排查关心「最近发生了什么」；服务层多取一条（{@code limit + 1}）判断
     * 是否还有更早的流水，用于置 {@code truncated}，不额外 count。
     *
     * <p>列顺序固定（record 位置映射）：id / change_type / change_qty / locked_qty /
     * stock_after / locked_stock_after / order_no / operator / remark / created_at。
     */
    @Select("SELECT id, change_type AS changeType, change_qty AS changeQty, locked_qty AS lockedQty, "
            + "stock_after AS stockAfter, locked_stock_after AS lockedStockAfter, order_no AS orderNo, "
            + "operator, remark, created_at AS createdAt "
            + "FROM pms_stock_log "
            + "WHERE deleted = 0 AND sku_id = #{skuId} AND created_at >= #{from} AND created_at < #{to} "
            + "ORDER BY created_at DESC, id DESC "
            + "LIMIT #{limit}")
    List<StocktakeGapRows.GapLogRow> gapLogs(@Param("skuId") Long skuId,
                                             @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to,
                                             @Param("limit") int limit);
}
