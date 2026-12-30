package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseInvoiceItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

/** 采购发票明细（M77）：一行 = 一张到货单的本次开票额。 */
@Mapper
public interface PurchaseInvoiceItemMapper extends BaseMapper<PurchaseInvoiceItem> {

    /** 某张票的全部明细行（行序正序）。 */
    @Select("""
            SELECT id, invoice_id, receipt_id, receipt_no, invoice_amount, red_amount, sort_no,
                   tenant_id, deleted
            FROM pms_purchase_invoice_item
            WHERE deleted = 0 AND invoice_id = #{invoiceId}
            ORDER BY sort_no, id
            """)
    List<PurchaseInvoiceItem> selectByInvoice(@Param("invoiceId") Long invoiceId);

    /**
     * 累加一行的已红冲额（M82）。
     *
     * <p><b>条件 UPDATE 守额度</b>：{@code red_amount + amount <= invoice_amount} 才生效，
     * 影响行数 0 表示额度已被并发抢走（同 M59 {@code addReturned}、M81 的票行锁）。
     * 直接 {@code updateById} 整行覆盖会丢掉并发写入的红冲额。
     */
    @Update("""
            UPDATE pms_purchase_invoice_item
            SET red_amount = red_amount + #{amount,jdbcType=DECIMAL}
            WHERE id = #{id} AND deleted = 0
              AND red_amount + #{amount,jdbcType=DECIMAL} <= invoice_amount
            """)
    int addRedAmount(@Param("id") Long id, @Param("amount") BigDecimal amount);
}
