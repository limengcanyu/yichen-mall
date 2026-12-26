package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.dto.SpuMinPrice;
import com.yichen.mall.product.entity.Sku;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 商品 SKU Mapper。库存操作均为条件原子更新，返回受影响行数。
 */
public interface SkuMapper extends BaseMapper<Sku> {

    /**
     * 下单锁定库存：可用库存扣减、锁定库存增加；可用不足时不生效。
     */
    @Update("UPDATE pms_sku SET stock = stock - #{qty}, locked_stock = locked_stock + #{qty} "
            + "WHERE id = #{skuId} AND deleted = 0 AND stock >= #{qty}")
    int lockStock(@Param("skuId") Long skuId, @Param("qty") Integer qty);

    /**
     * 支付确认：锁定库存正式扣减（可用库存已在下单时扣掉）。
     */
    @Update("UPDATE pms_sku SET locked_stock = locked_stock - #{qty} "
            + "WHERE id = #{skuId} AND deleted = 0 AND locked_stock >= #{qty}")
    int confirmDeduct(@Param("skuId") Long skuId, @Param("qty") Integer qty);

    /**
     * 盘点式覆盖可用库存（绝对值）。
     */
    @Update("UPDATE pms_sku SET stock = #{stock} WHERE id = #{skuId} AND deleted = 0")
    int setStock(@Param("skuId") Long skuId, @Param("stock") Integer stock);

    /**
     * 覆盖规格售价（M50）：价格是「最终值覆盖」语义，不做增减、不加版本号，后写覆盖即预期。
     */
    @Update("UPDATE pms_sku SET price = #{price} WHERE id = #{skuId} AND deleted = 0")
    int updatePrice(@Param("skuId") Long skuId, @Param("price") BigDecimal price);

    /**
     * 覆盖采购成本价（M61）。{@code costPrice} 传 null 表示清空（未维护）——
     * 必须用 {@code jdbcType=DECIMAL} 显式声明，否则 MyBatis 对 null 的默认 JDBC 类型在部分驱动上不可写。
     */
    @Update("UPDATE pms_sku SET cost_price = #{costPrice,jdbcType=DECIMAL} WHERE id = #{skuId} AND deleted = 0")
    int updateCostPrice(@Param("skuId") Long skuId, @Param("costPrice") BigDecimal costPrice);

    /**
     * 补货/纠错式增减可用库存；结果为负时不生效。
     */
    @Update("UPDATE pms_sku SET stock = stock + #{delta} "
            + "WHERE id = #{skuId} AND deleted = 0 AND stock + #{delta} >= 0")
    int adjustStock(@Param("skuId") Long skuId, @Param("delta") Integer delta);

    /**
     * 取消/超时回补：锁定库存释放回可用库存。
     */
    @Update("UPDATE pms_sku SET stock = stock + #{qty}, locked_stock = locked_stock - #{qty} "
            + "WHERE id = #{skuId} AND deleted = 0 AND locked_stock >= #{qty}")
    int unlockReplenish(@Param("skuId") Long skuId, @Param("qty") Integer qty);

    /**
     * 低库存 SKU：可售库存（stock - locked_stock）小于等于阈值，按可售升序、ID 升序取前 limit 条。
     *
     * <p>阈值 &lt; 0 时由服务层直接返回空，不发 SQL；禁用 SKU 不参与。
     */
    @Select("SELECT k.id AS id, k.name AS sku_name, k.stock AS stock, k.locked_stock AS locked_stock, "
            + "COALESCE(s.name, '商品已删除') AS spu_name "
            + "FROM pms_sku k LEFT JOIN pms_spu s ON s.id = k.spu_id "
            + "WHERE k.deleted = 0 AND k.status = 1 AND k.stock - k.locked_stock <= #{threshold} "
            + "ORDER BY (k.stock - k.locked_stock) ASC, k.id ASC LIMIT #{limit}")
    List<Map<String, Object>> selectLowStock(@Param("threshold") int threshold, @Param("limit") int limit);

    /** 低库存 SKU 总数（不限前 10），看板待办用。 */
    @Select("SELECT COUNT(*) FROM pms_sku "
            + "WHERE deleted = 0 AND status = 1 AND stock - locked_stock <= #{threshold}")
    long countLowStock(@Param("threshold") int threshold);

    /** 回写规格编码（先插后回写，仅对尚未写码的行生效，幂等）。 */
    @Update("UPDATE pms_sku SET sku_no = #{skuNo} WHERE id = #{skuId} AND deleted = 0 "
            + "AND (sku_no IS NULL OR sku_no = '')")
    int fillSkuNo(@Param("skuId") Long skuId, @Param("skuNo") String skuNo);

    /**
     * 批量补齐空规格编码（{@code {spuNo}-{skuId}}）。
     * <p>子查询取值而非 JOIN UPDATE：JOIN 在租户插件改写下的行为不够确定，子查询里 {@code pms_spu}
     * 也会被正常追加租户条件。只更新空码行，幂等。
     */
    @Update("UPDATE pms_sku SET sku_no = CONCAT((SELECT p.spu_no FROM pms_spu p WHERE p.id = pms_sku.spu_id), "
            + "'-', LPAD(id, 4, '0')) WHERE deleted = 0 AND (sku_no IS NULL OR sku_no = '') "
            + "AND EXISTS (SELECT 1 FROM pms_spu p WHERE p.id = pms_sku.spu_id AND p.deleted = 0 "
            + "AND p.spu_no IS NOT NULL AND p.spu_no <> '')")
    int backfillSkuNo();

    /**
     * 批量取多个 SPU 的最低<b>成交价</b>，口径与 {@code SpuService.MIN_PRICE_SQL} 一致：
     * 单 SKU 取 {@code MIN(生效促销价, 原价)}（M31 限时折扣），同 SPU 再取最低。
     *
     * <p>调用方必须保证 {@code spuIds} 非空，空集合会拼出非法 SQL。
     *
     * <p><b>不写租户条件</b>：{@code TenantLineInnerInterceptor} 会改写语句里的每张表（含相关子查询与
     * JOIN，M43 用 general log 实测确认），手拼只会让同一条件出现两次并让隔离契约失去单一来源。
     */
    @Select("<script>SELECT s.spu_id AS spuId, MIN(LEAST(s.price, COALESCE(("
            + "SELECT MIN(i.promo_price) FROM mkt_flash_sale_item i"
            + " JOIN mkt_flash_sale f ON f.id = i.sale_id"
            + " WHERE i.sku_id = s.id AND i.deleted = 0 AND f.deleted = 0 AND f.enabled = 1"
            + " AND f.start_time &lt;= NOW() AND f.end_time &gt; NOW()), s.price))) AS minPrice"
            + " FROM pms_sku s WHERE s.deleted = 0 AND s.spu_id IN "
            + "<foreach collection='spuIds' item='spuId' open='(' separator=',' close=')'>#{spuId}</foreach> "
            + "GROUP BY s.spu_id</script>")
    List<SpuMinPrice> selectMinPrices(@Param("spuIds") Collection<Long> spuIds);
}
