package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 结算试算请求（M29）：与下单同一批 skuIds，数量取购物车中的数量。
 *
 * <p>只读试算，不锁库存、不落库、不锁券；H5 结算页据此展示商品额 / 优惠 / 运费 / 实付四行。
 */
@Schema(description = "结算试算请求")
public class OrderEstimateRequest {

    @Schema(description = "要结算的 SKU ID 列表（数量取自购物车）", example = "[1001, 1002]",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "请选择要结算的商品")
    @Size(max = 100, message = "一次最多结算 100 种商品")
    private List<@NotNull(message = "SKU ID 不能为空") Long> skuIds;

    @Schema(description = "试算使用的用户券 ID，空表示不用券", example = "21")
    private Long userCouponId;

    @Schema(description = "试算使用的积分数量（100 的整数倍），超过可用或上限时按上限回显", example = "500")
    private Integer pointsUsed;

    public List<Long> getSkuIds() {
        return skuIds;
    }

    public void setSkuIds(List<Long> skuIds) {
        this.skuIds = skuIds;
    }

    public Long getUserCouponId() {
        return userCouponId;
    }

    public void setUserCouponId(Long userCouponId) {
        this.userCouponId = userCouponId;
    }

    public Integer getPointsUsed() {
        return pointsUsed;
    }

    public void setPointsUsed(Integer pointsUsed) {
        this.pointsUsed = pointsUsed;
    }
}
