package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.PurchaseInvoiceRed;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * 采购红字发票 Mapper（M82）。
 *
 * <p>红冲单是追加型事实：只插不更不删。额度全部锚在
 * {@code pms_purchase_invoice_item.red_amount}（{@link PurchaseInvoiceItemMapper#addRedAmount}），
 * 本 Mapper 只负责审计读写。
 */
@Mapper
public interface PurchaseInvoiceRedMapper extends BaseMapper<PurchaseInvoiceRed> {

    /** 某张蓝字票的红冲记录（红冲日期倒序 → id 倒序，保证同一天多条时稳定）。 */
    @Select("""
            SELECT id, red_no, invoice_no, supplier_name, red_invoice_no, red_date, amount,
                   tax_rate, tax_amount, item_count, reason, remark, created_by, created_at
            FROM pms_purchase_invoice_red
            WHERE deleted = 0 AND invoice_id = #{invoiceId}
            ORDER BY red_date DESC, id DESC
            """)
    List<PurchaseInvoiceRedRow> selectByInvoice(@Param("invoiceId") Long invoiceId);

    /** 一批红冲单的明细行（一次 IN，避免逐单查）。 */
    @Select("""
            <script>
            SELECT red_id, receipt_no, amount
            FROM pms_purchase_invoice_red_item
            WHERE deleted = 0 AND red_id IN
            <foreach collection="redIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY red_id, sort_no
            </script>
            """)
    List<RedItemRow> selectItems(@Param("redIds") List<Long> redIds);

    /** 某张蓝字票已红冲合计（不含税）。空集时 {@code SUM} 为 NULL，必须 COALESCE（M68/M79 同一个坑）。 */
    @Select("SELECT COALESCE(SUM(amount), 0) FROM pms_purchase_invoice_red WHERE deleted = 0 AND invoice_id = #{invoiceId}")
    BigDecimal sumRedOfInvoice(@Param("invoiceId") Long invoiceId);

    /** 一批票的已红冲合计（台账一次 IN，避免逐行查）。 */
    @Select("""
            <script>
            SELECT invoice_id, COALESCE(SUM(amount), 0) AS red_amount
            FROM pms_purchase_invoice_red
            WHERE deleted = 0 AND invoice_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            GROUP BY invoice_id
            </script>
            """)
    List<InvoiceRedRow> selectRedByInvoices(@Param("ids") Collection<Long> ids);

    /**
     * 同租户同供应商下「同号红字发票」的现存张数。
     *
     * <p>红字票号与 M77 的蓝字票号分开校（两套票号体系，蓝字是供应商开给我们的、
     * 红字也是供应商开给我们的，但业务上各成一套，不能互相占用）。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM pms_purchase_invoice_red
            WHERE deleted = 0 AND red_invoice_no = #{redInvoiceNo}
            <choose>
                <when test="supplierId == null">AND supplier_id IS NULL</when>
                <otherwise>AND supplier_id = #{supplierId}</otherwise>
            </choose>
            <if test="excludeId != null">AND id &lt;&gt; #{excludeId}</if>
            </script>
            """)
    long countRedInvoiceNo(@Param("supplierId") Long supplierId,
                           @Param("redInvoiceNo") String redInvoiceNo,
                           @Param("excludeId") Long excludeId);
}
