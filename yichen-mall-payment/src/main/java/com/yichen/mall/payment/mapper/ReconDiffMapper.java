package com.yichen.mall.payment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.payment.entity.ReconDiff;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 支付对账差异 Mapper（M54）。
 */
@Mapper
public interface ReconDiffMapper extends BaseMapper<ReconDiff> {

    /**
     * 按差异类型统计（详情页的分型胶囊）。
     *
     * <p><b>select 列顺序必须与 {@link TypeCount} 字段声明顺序逐列一致</b>——MyBatis 映射 record
     * 走位置自动映射、不认 {@code AS} 别名（M53 踩过：别名写对但顺序错，spu_name 落进 spuId 直接
     * 报 {@code Cannot determine value type}）。
     */
    @Select("SELECT diff_type, COUNT(*), SUM(status = 0) FROM oms_recon_diff "
            + "WHERE batch_id = #{batchId} AND deleted = 0 GROUP BY diff_type ORDER BY diff_type")
    List<TypeCount> countByType(@Param("batchId") Long batchId);

    /**
     * 某批次各类型的差异笔数与待处理笔数。
     *
     * @param diffType 1 渠道独有 2 库内独有 3 金额不符
     * @param total    该类型总笔数
     * @param pending  该类型待处理笔数
     */
    record TypeCount(Integer diffType, Long total, Long pending) {
    }
}
