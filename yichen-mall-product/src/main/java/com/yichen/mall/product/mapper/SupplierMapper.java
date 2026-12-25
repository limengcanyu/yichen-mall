package com.yichen.mall.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.product.entity.Supplier;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 供应商 Mapper（M57）。
 */
public interface SupplierMapper extends BaseMapper<Supplier> {

    /**
     * 供应商列表的「关联 SKU」计数行。
     *
     * <p><b>列顺序必须与字段声明顺序一致</b>：MyBatis 给 record 做位置自动映射、不认 {@code AS} 别名
     * （M53 踩过），改 select 时先对齐这里。
     */
    record SupplierSkuCount(Long supplierId, Long skuCount) {
    }

    /**
     * 回写供应商编码（先插后回写，仅对尚未写码的行生效，幂等）。
     */
    @Update("UPDATE pms_supplier SET code = #{code} WHERE id = #{id} AND deleted = 0 "
            + "AND (code IS NULL OR code = '')")
    int fillCode(@Param("id") Long id, @Param("code") String code);

    /**
     * 每个供应商关联的 SKU 数（供应商列表的「关联 SKU」列）。
     *
     * <p>一次 {@code GROUP BY} 聚合，不给 {@code pms_supplier} 落冗余计数列（与全仓口径一致）。
     */
    @Select("SELECT supplier_id, COUNT(*) FROM pms_sku "
            + "WHERE deleted = 0 AND supplier_id IS NOT NULL GROUP BY supplier_id")
    List<SupplierSkuCount> countSkuBySupplier();
}
