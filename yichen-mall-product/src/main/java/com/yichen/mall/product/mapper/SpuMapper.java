package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.Spu;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 商品 SPU Mapper。
 */
public interface SpuMapper extends BaseMapper<Spu> {

    /**
     * 回写商品编码：先插后回写（编码派生自增 id，天然唯一），仅对尚未写码的行生效，幂等。
     */
    @Update("UPDATE pms_spu SET spu_no = #{spuNo} WHERE id = #{spuId} AND deleted = 0 "
            + "AND (spu_no IS NULL OR spu_no = '')")
    int fillSpuNo(@Param("spuId") Long spuId, @Param("spuNo") String spuNo);

    /** 支付成功累加销量（口径 = 已付款件数，取消不回退）。 */
    @Update("UPDATE pms_spu SET sold_count = sold_count + #{qty} WHERE id = #{spuId} AND deleted = 0")
    int incrementSoldCount(@Param("spuId") Long spuId, @Param("qty") Integer qty);
}
