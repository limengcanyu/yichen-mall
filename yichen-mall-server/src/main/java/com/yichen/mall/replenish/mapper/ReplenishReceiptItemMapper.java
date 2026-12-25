package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.ReplenishReceiptItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 补货到货明细（M56）。到货行本身只新增、不修改；
 * 唯一被后续写的是 M59 的 {@code returned_qty}（累计已退），且只走下面两条条件 UPDATE。
 */
@Mapper
public interface ReplenishReceiptItemMapper extends BaseMapper<ReplenishReceiptItem> {

    /**
     * 累加已退件数（M59）：{@code rejected_qty - returned_qty >= qty} 才生效，超退/并发被抢返回 0。
     *
     * <p>额度校验必须落在这条 UPDATE 的 WHERE 里：先查再写会在并发下把同一批拒收退两次。
     */
    @Update("UPDATE pms_replenish_receipt_item SET returned_qty = returned_qty + #{qty}, updated_at = NOW() "
            + "WHERE id = #{id} AND deleted = 0 AND rejected_qty - returned_qty >= #{qty}")
    int addReturned(@Param("id") Long id, @Param("qty") Integer qty);

    /**
     * 取消退货单时回减已退件数（M59）。已退不足则 0 行——正常流程不该出现，
     * 兜底防止把额度减成负数。
     */
    @Update("UPDATE pms_replenish_receipt_item SET returned_qty = returned_qty - #{qty}, updated_at = NOW() "
            + "WHERE id = #{id} AND deleted = 0 AND returned_qty >= #{qty}")
    int releaseReturned(@Param("id") Long id, @Param("qty") Integer qty);
}
