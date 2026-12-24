package com.yichen.mall.product.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.product.entity.Sku;
import com.yichen.mall.product.mapper.SkuMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * SKU 改价（M50）：唯一写库入口，单条改价与批量改价都走这里。
 *
 * <p>语义是「最终值覆盖」：不做 DELTA 增减（价格没有「加 20 元」的业务含义，秒杀价走 M31 活动）、
 * 不做乐观锁（后写覆盖即预期）、不写价格流水（没有价格日志表，审计靠应用日志）。
 *
 * <p>改价<b>不影响任何已生成订单</b>：{@code oms_order_item.sku_price} 是下单快照；购物车与列表是实时取价，
 * 改完立即生效。
 */
@Service
public class SkuPriceService {

    private static final Logger log = LoggerFactory.getLogger(SkuPriceService.class);

    /** 与 {@code pms_sku.price DECIMAL(10,2)} 一致：两位小数。 */
    public static final int PRICE_SCALE = 2;

    /** 列宽 {@code DECIMAL(10,2)} 的上限，超出会被 MySQL 截断，必须前置拒绝。 */
    public static final BigDecimal MAX_PRICE = new BigDecimal("99999999.99");

    private final SkuMapper skuMapper;

    public SkuPriceService(SkuMapper skuMapper) {
        this.skuMapper = skuMapper;
    }

    /** 改价结果：改前与改后都给出来，调用方据此算涨/降。 */
    public record PriceChange(Long id, String skuNo, String skuName, BigDecimal priceBefore, BigDecimal priceAfter) {
    }

    public PriceChange change(Long skuId, BigDecimal price) {
        Sku sku = skuMapper.selectById(skuId);
        if (sku == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在");
        }
        BigDecimal target = normalize(price);
        BigDecimal before = sku.getPrice();
        if (skuMapper.updatePrice(skuId, target) == 0) {
            if (skuMapper.selectById(skuId) == null) {
                throw new BizException(ResultCode.NOT_FOUND.getCode(), "SKU 不存在");
            }
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "改价失败，请重试");
        }
        log.info("SKU {}（{}）价格 {} → {}", skuId, sku.getSkuNo(), before, target);
        return new PriceChange(skuId, sku.getSkuNo(), sku.getName(), before, target);
    }

    /**
     * 价格归一：校验（> 0、最多两位小数、不超过列宽上限）并补齐两位小数。
     *
     * <p><b>超两位小数直接拒绝而不是四舍五入</b>：批量改价的价格就是唯一目的，静默改数会让运营以为
     * 填的 19.999 生效成了 19.999。与 M44-2 商品导入的「warning + 四舍五入」有意不同。
     *
     * <p>包内可见，供 {@link SkuPriceImportService} 预览复用同一套规则。
     */
    static BigDecimal normalize(BigDecimal price) {
        if (price == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "价格不能为空");
        }
        if (price.signum() <= 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "价格必须大于 0");
        }
        if (price.stripTrailingZeros().scale() > PRICE_SCALE) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "价格最多两位小数：" + price.toPlainString());
        }
        if (price.compareTo(MAX_PRICE) > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "价格不能超过 " + MAX_PRICE.toPlainString());
        }
        return price.setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }
}
