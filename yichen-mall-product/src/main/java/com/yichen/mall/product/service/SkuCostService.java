package com.yichen.mall.product.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * SKU 采购成本价（M61）：唯一写库入口，单条设置与商品编辑的 {@code skus[].costPrice} 都走这里。
 *
 * <p>三条硬口径：
 * <ol>
 *   <li><b>空 ≠ 0</b>：{@code cost_price} 为空表示「未维护」，金额链条一律为 {@code null}（不是 0），
 *       页面显示 {@code —}；0 不是合法成本价，DTO 里的 0 只是「清空」的写法；</li>
 *   <li><b>改价不回刷历史单</b>：本类只改 {@code pms_sku.cost_price}（当前价），
 *       补货单明细上的 {@code cost_price} 是生成时快照，历史金额不受影响；</li>
 *   <li><b>超两位小数直接拒绝</b>，不四舍五入——静默改数会让财务对不上（与 M50 改价同法）。</li>
 * </ol>
 *
 * <p>成本价不参与买家侧任何展示与算价：它是采购 / 财务口径的字段。
 */
@Service
public class SkuCostService {

    private static final Logger log = LoggerFactory.getLogger(SkuCostService.class);

    /** 与 {@code pms_sku.cost_price DECIMAL(10,2)} 一致：两位小数。 */
    public static final int COST_SCALE = 2;

    /** 列宽 {@code DECIMAL(10,2)} 的上限。 */
    public static final BigDecimal MAX_COST = new BigDecimal("99999999.99");

    private final SkuMapper skuMapper;

    public SkuCostService(SkuMapper skuMapper) {
        this.skuMapper = skuMapper;
    }

    /** 设置结果：改后值一并返回（清空时为空）。 */
    public record CostChange(Long skuId, String skuNo, String skuName, BigDecimal costPrice) {
    }

    /**
     * 设置 / 清空成本价。
     *
     * <p>M89 打点：成本价进应付与毛利，属于「动钱」的写操作，必须留痕（含改前值）。
     * 商品编辑里的 {@code skus[].costPrice} 不走这里，故不在本批审计范围。
     *
     * @param costPrice {@code null} 或 {@code 0} 清空、{@code > 0} 设置
     */
    @AuditAction(module = OperModules.GOODS, action = "sku.cost-price", name = "改成本价", targetType = "sku")
    public CostChange change(Long skuId, BigDecimal costPrice) {
        Sku sku = skuMapper.selectById(skuId);
        if (sku == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在：" + skuId);
        }
        BigDecimal target = normalize(costPrice);
        if (skuMapper.updateCostPrice(skuId, target) == 0) {
            if (skuMapper.selectById(skuId) == null) {
                throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在：" + skuId);
            }
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "设置成本价失败，请重试");
        }
        log.info("SKU {}（{}）成本价 {} → {}", skuId, sku.getSkuNo(), sku.getCostPrice(), target);
        AuditContext.summary("把「" + sku.getSkuNo() + "」成本价从 " + money(sku.getCostPrice())
                + " 改成 " + money(target));
        AuditContext.target(skuId, sku.getSkuNo());
        AuditContext.detail("skuName", sku.getName());
        AuditContext.detail("costBefore", money(sku.getCostPrice()));
        AuditContext.detail("costAfter", money(target));
        return new CostChange(skuId, sku.getSkuNo(), sku.getName(), target);
    }

    /** 金额展示：空表示未维护（不写成 0.00，避免看着像「免费」）。 */
    private static String money(BigDecimal value) {
        return value == null ? "未维护" : value.setScale(COST_SCALE, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * 成本价归一：{@code null} / {@code 0} → {@code null}（清空），其余校验后补两位小数。
     *
     * <p>公开 static，供 {@code SpuService} 的商品编辑三态复用——两处禁止各写一套校验。
     */
    public static BigDecimal normalize(BigDecimal costPrice) {
        if (costPrice == null || costPrice.signum() == 0) {
            return null;
        }
        if (costPrice.signum() < 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "成本价必须大于 0");
        }
        if (costPrice.stripTrailingZeros().scale() > COST_SCALE) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "成本价最多两位小数：" + costPrice.toPlainString());
        }
        if (costPrice.compareTo(MAX_COST) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "成本价不能超过 " + MAX_COST.toPlainString());
        }
        return costPrice.setScale(COST_SCALE, RoundingMode.HALF_UP);
    }
}
