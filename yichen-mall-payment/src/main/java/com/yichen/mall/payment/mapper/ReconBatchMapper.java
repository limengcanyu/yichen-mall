package com.yichen.mall.payment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.payment.entity.ReconBatch;
import org.apache.ibatis.annotations.Mapper;

/**
 * 支付对账批次 Mapper（M54）。
 *
 * <p>状态流转一律在 {@code ReconService} 用条件更新 wrapper 完成（{@code eq(status, 期望值)}），
 * 不在这里提供整行覆盖的方法。
 */
@Mapper
public interface ReconBatchMapper extends BaseMapper<ReconBatch> {
}
