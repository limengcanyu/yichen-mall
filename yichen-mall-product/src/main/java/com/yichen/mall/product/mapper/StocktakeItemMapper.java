package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.dto.StocktakeCounts;
import com.yichen.mall.product.dto.StocktakeMonthDiff;
import com.yichen.mall.product.entity.StocktakeItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 库存盘点明细 Mapper（M62）。
 *
 * <p>差异、盘盈、盘亏全部现算（{@code counted_qty - book_qty}），**不落列**：
 * 一旦落列，改实盘忘改差异就会留下第二套真相。
 *
 * <p>不写租户条件：{@code TenantLineInnerInterceptor} 会改写语句里的每一张表。
 * 手写 {@code deleted = 0} 是必须的——自定义 {@code @Select} 不会走 MyBatis-Plus 的逻辑删除。
 */
public interface StocktakeItemMapper extends BaseMapper<StocktakeItem> {

    /** 一页单据的汇总：已盘行数 / 差异行数 / 盘盈件数 / 盘亏件数（一次 IN 查询，避免每行两次 count）。 */
    @Select("<script>SELECT stocktake_id AS stocktakeId, "
            + "SUM(CASE WHEN counted_qty IS NOT NULL THEN 1 ELSE 0 END) AS countedCount, "
            + "SUM(CASE WHEN counted_qty IS NOT NULL AND counted_qty &lt;&gt; book_qty THEN 1 ELSE 0 END) AS diffCount, "
            + "SUM(CASE WHEN counted_qty &gt; book_qty THEN counted_qty - book_qty ELSE 0 END) AS gainQty, "
            + "SUM(CASE WHEN counted_qty &lt; book_qty THEN book_qty - counted_qty ELSE 0 END) AS lossQty "
            + "FROM pms_stocktake_item WHERE deleted = 0 AND stocktake_id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> "
            + "GROUP BY stocktake_id</script>")
    List<StocktakeCounts> summarize(@Param("ids") Collection<Long> ids);

    /** 本月已完成的盘盈盘亏件数（KPI）。{@code from} 为当月 1 日 00:00。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN i.counted_qty > i.book_qty THEN i.counted_qty - i.book_qty ELSE 0 END), 0) AS gainQty, "
            + "COALESCE(SUM(CASE WHEN i.counted_qty < i.book_qty THEN i.book_qty - i.counted_qty ELSE 0 END), 0) AS lossQty "
            + "FROM pms_stocktake_item i JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 AND t.finished_at >= #{from}")
    StocktakeMonthDiff monthDiff(@Param("from") LocalDateTime from);
}
