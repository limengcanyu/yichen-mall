package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.dto.SpuMinPrice;
import com.yichen.mall.product.entity.Sku;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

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
     * 批量取多个 SPU 的最低 SKU 价，口径与 {@code SpuService.MIN_PRICE_SQL} 一致（同 SPU 最低价）。
     *
     * <p>调用方必须保证 {@code spuIds} 非空，空集合会拼出非法 SQL。
     */
    @Select("<script>SELECT spu_id AS spuId, MIN(price) AS minPrice FROM pms_sku "
            + "WHERE deleted = 0 AND tenant_id = #{tenantId} AND spu_id IN "
            + "<foreach collection='spuIds' item='spuId' open='(' separator=',' close=')'>#{spuId}</foreach> "
            + "GROUP BY spu_id</script>")
    List<SpuMinPrice> selectMinPrices(@Param("spuIds") Collection<Long> spuIds,
                                      @Param("tenantId") Long tenantId);
}
