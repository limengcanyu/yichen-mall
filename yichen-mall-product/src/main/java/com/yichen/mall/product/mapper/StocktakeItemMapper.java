package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.dto.StocktakeCounts;
import com.yichen.mall.product.dto.StocktakeMonthDiff;
import com.yichen.mall.product.dto.StocktakeReasonRows;
import com.yichen.mall.product.dto.StocktakeTrendRows;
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

    // ------------------------------------------------- M63 差异分析（纯读，三视图同口径）

    /**
     * 月度趋势分桶（M63）：区间 {@code [from, to)} 内按完成月份聚合。
     *
     * <p>空月不在这里补——服务层按月份序列补零，SQL 只出「有单的月」。
     *
     * <p>月份用 {@code LEFT(finished_at, 7)}（{@code datetime → "yyyy-MM"}）而不是
     * {@code DATE_FORMAT(..., '%Y-%m')}：后者会让租户插件（JSqlParser 5.4）在解析同语句里
     * 后续的 {@code CASE WHEN ... <> ...} 时抛 {@code ParseException}（实测 500），
     * 换 {@code LEFT} 后正常。别名也不用 {@code month}（与函数名同形）。
     */
    @Select("SELECT LEFT(t.finished_at, 7) AS monthKey, "
            + "COUNT(DISTINCT t.id) AS finishedCount, "
            + "COUNT(DISTINCT i.sku_id) AS skuCount, "
            + "SUM(CASE WHEN i.counted_qty IS NOT NULL THEN 1 ELSE 0 END) AS countedLines, "
            + "SUM(CASE WHEN i.counted_qty IS NOT NULL AND i.counted_qty <> i.book_qty THEN 1 ELSE 0 END) AS diffLines, "
            + "COALESCE(SUM(CASE WHEN i.counted_qty > i.book_qty THEN i.counted_qty - i.book_qty ELSE 0 END), 0) AS gainQty, "
            + "COALESCE(SUM(CASE WHEN i.counted_qty < i.book_qty THEN i.book_qty - i.counted_qty ELSE 0 END), 0) AS lossQty "
            + "FROM pms_stocktake_item i JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 "
            + "AND t.finished_at >= #{from} AND t.finished_at < #{to} "
            + "GROUP BY LEFT(t.finished_at, 7) "
            + "ORDER BY LEFT(t.finished_at, 7)")
    List<StocktakeTrendRows.MonthBucket> monthBuckets(@Param("from") LocalDateTime from,
                                                      @Param("to") LocalDateTime to);

    /**
     * 商品差异排行（M63）：区间内按 SKU 聚合，方向只影响 HAVING 与排序（0 差异的 SKU 不进榜）。
     *
     * <p>显示名优先取当前主数据（{@code pms_sku} / {@code pms_spu}），缺失回退明细快照；
     * <b>差异量永远来自明细快照</b>（{@code book_qty}），不因改名改价重算。
     *
     * <p>「最近一次的差异」<b>不在这里取</b>：原先用 {@code GROUP_CONCAT(... ORDER BY ...)} 取首段，
     * 但租户插件（JSqlParser 5.4）解析不了函数内 ORDER BY，接口直接 500。改为由
     * {@link #skuRecentDiffs} 补一次 IN 查询（≤20 个 SKU × 次数，行数很小），Java 取每个 SKU 首行。
     */
    @Select("<script>SELECT i.sku_id AS skuId, "
            + "COALESCE(MAX(s.sku_no), MAX(i.sku_no)) AS skuNo, "
            + "COALESCE(MAX(s.name), MAX(i.sku_name)) AS skuName, "
            + "COALESCE(MAX(p.name), MAX(i.spu_name)) AS spuName, "
            + "COUNT(*) AS times, "
            + "COALESCE(SUM(CASE WHEN i.counted_qty &gt; i.book_qty THEN i.counted_qty - i.book_qty ELSE 0 END), 0) AS gainQty, "
            + "COALESCE(SUM(CASE WHEN i.counted_qty &lt; i.book_qty THEN i.book_qty - i.counted_qty ELSE 0 END), 0) AS lossQty, "
            + "MAX(t.finished_at) AS lastFinishedAt "
            + "FROM pms_stocktake_item i "
            + "JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "LEFT JOIN pms_sku s ON s.id = i.sku_id AND s.deleted = 0 "
            + "LEFT JOIN pms_spu p ON p.id = s.spu_id AND p.deleted = 0 "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 AND i.counted_qty IS NOT NULL "
            + "AND t.finished_at &gt;= #{from} AND t.finished_at &lt; #{to} "
            + "GROUP BY i.sku_id "
            + "<choose>"
            + "<when test=\"direction == 'gain'\">"
            + "HAVING COALESCE(SUM(CASE WHEN i.counted_qty &gt; i.book_qty "
            + "THEN i.counted_qty - i.book_qty ELSE 0 END), 0) &gt; 0 "
            + "ORDER BY gainQty DESC, i.sku_id ASC "
            + "</when>"
            + "<otherwise>"
            + "HAVING COALESCE(SUM(CASE WHEN i.counted_qty &lt; i.book_qty "
            + "THEN i.book_qty - i.counted_qty ELSE 0 END), 0) &gt; 0 "
            + "ORDER BY lossQty DESC, i.sku_id ASC "
            + "</otherwise>"
            + "</choose>"
            + "LIMIT #{limit}</script>")
    List<StocktakeTrendRows.RankingRow> skuRanking(@Param("from") LocalDateTime from,
                                                   @Param("to") LocalDateTime to,
                                                   @Param("direction") String direction,
                                                   @Param("limit") int limit);

    /**
     * 排行里的「最近一次差异」（M63）：候补 SKU 在区间内的明细，按 SKU + 完成时间倒序。
     *
     * <p>调用方按 {@code skuId} 取<b>首行</b>即最近一次（本查询已排序，不再用窗口函数——
     * 同 {@link #skuRanking} 注：JSqlParser 5.4 对复杂函数支持有限）。只取 3 列，行数 = 入选 SKU 数 × 被盘次数。
     */
    @Select("<script>SELECT i.sku_id AS skuId, (i.counted_qty - i.book_qty) AS diff, "
            + "t.finished_at AS finishedAt "
            + "FROM pms_stocktake_item i JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 AND i.counted_qty IS NOT NULL "
            + "AND t.finished_at &gt;= #{from} AND t.finished_at &lt; #{to} "
            + "AND i.sku_id IN <foreach collection='skuIds' item='skuId' open='(' separator=',' close=')'>#{skuId}</foreach> "
            + "ORDER BY i.sku_id ASC, t.finished_at DESC, t.id DESC, i.id DESC</script>")
    List<StocktakeTrendRows.RecentRow> skuRecentDiffs(@Param("skuIds") Collection<Long> skuIds,
                                                      @Param("from") LocalDateTime from,
                                                      @Param("to") LocalDateTime to);

    /** 单 SKU 差异历史（M63）：区间内该 SKU 每张已完成单一行，按完成时间倒序。 */
    @Select("SELECT t.id AS stocktakeId, t.stocktake_no AS stocktakeNo, t.finished_at AS finishedAt, "
            + "i.sku_no AS skuNo, i.sku_name AS skuName, i.spu_name AS spuName, "
            + "i.book_qty AS bookQty, i.counted_qty AS countedQty, "
            + "(i.counted_qty - i.book_qty) AS diffQty "
            + "FROM pms_stocktake_item i JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 AND i.counted_qty IS NOT NULL "
            + "AND i.sku_id = #{skuId} AND t.finished_at >= #{from} AND t.finished_at < #{to} "
            + "ORDER BY t.finished_at DESC, t.id DESC, i.id DESC")
    List<StocktakeTrendRows.HistoryRow> skuHistory(@Param("skuId") Long skuId,
                                                   @Param("from") LocalDateTime from,
                                                   @Param("to") LocalDateTime to);

    // ------------------------------------------------- M64 差异归因（纯读 + 行级归类列）

    /**
     * 按原因分组的归因汇总（M64）：与 M63 趋势<b>完全同一套计入条件</b>
     * （{@code status = 3} + {@code counted_qty IS NOT NULL} + {@code finished_at ∈ [from, to)} + 差异现算）。
     *
     * <p>三条口径：
     * <ol>
     *   <li>{@code direction} 只认 {@code gain} / {@code loss}，只影响「取哪个方向的行」与「件数取正」；</li>
     *   <li>{@code reason_code} 用 {@code COALESCE(..., '')} 归一，空串即「未归因」（库里是 NULL）；
     *       行数别名用 {@code lineCount}——{@code LINES} 是 MySQL 关键字，{@code AS lines} 直接 1064；</li>
     *   <li>件数按方向取正（盘盈 {@code counted − book}、盘亏 {@code book − counted}），
     *       与 {@code trend} 的 {@code gainQty} / {@code lossQty} 同口径——e2e 会交叉断言两者相等。</li>
     * </ol>
     */
    @Select("<script>SELECT COALESCE(i.reason_code, '') AS reasonCode, COUNT(*) AS lineCount, "
            + "<choose>"
            + "<when test=\"direction == 'gain'\">"
            + "COALESCE(SUM(i.counted_qty - i.book_qty), 0) AS qty "
            + "FROM pms_stocktake_item i JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 AND i.counted_qty IS NOT NULL "
            + "AND t.finished_at &gt;= #{from} AND t.finished_at &lt; #{to} "
            + "AND i.counted_qty &gt; i.book_qty "
            + "</when>"
            + "<otherwise>"
            + "COALESCE(SUM(i.book_qty - i.counted_qty), 0) AS qty "
            + "FROM pms_stocktake_item i JOIN pms_stocktake t ON t.id = i.stocktake_id "
            + "WHERE i.deleted = 0 AND t.deleted = 0 AND t.status = 3 AND i.counted_qty IS NOT NULL "
            + "AND t.finished_at &gt;= #{from} AND t.finished_at &lt; #{to} "
            + "AND i.counted_qty &lt; i.book_qty "
            + "</otherwise>"
            + "</choose>"
            + "GROUP BY COALESCE(i.reason_code, '')</script>")
    List<StocktakeReasonRows.ReasonBucket> reasonBuckets(@Param("from") LocalDateTime from,
                                                         @Param("to") LocalDateTime to,
                                                         @Param("direction") String direction);
}
