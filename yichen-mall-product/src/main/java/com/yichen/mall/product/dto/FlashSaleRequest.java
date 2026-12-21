package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 限时折扣新建/编辑请求（M31）：活动头 + 1~50 条 SKU 促销价明细。
 *
 * <p>明细整组覆盖：编辑时旧明细逻辑删后重插，历史订单明细是快照不受影响。
 */
@Schema(description = "限时折扣请求：活动头 + 明细（1~50 条）")
public class FlashSaleRequest {

    @Schema(description = "活动名称，1–32 字且不重名", example = "周末数码闪促")
    @NotBlank(message = "请填写活动名称")
    @Size(max = 32, message = "活动名称不能超过 32 个字")
    private String name;

    @Schema(description = "开始时间（含）", example = "2026-12-20T00:00:00")
    @NotNull(message = "请填写活动开始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间（不含），必须晚于开始时间与当前时间", example = "2026-12-27T23:59:59")
    @NotNull(message = "请填写活动结束时间")
    private LocalDateTime endTime;

    @Schema(description = "1 启用 0 停用，缺省启用", allowableValues = {"0", "1"}, example = "1")
    private Integer enabled;

    @Schema(description = "排序，越小越优先", example = "10")
    private Integer sortNo;

    @Schema(description = "商品明细：同一活动内 SKU 不可重复")
    @NotEmpty(message = "请至少选择一个商品规格")
    @Size(max = 50, message = "一条活动最多 50 个商品规格")
    @Valid
    private List<Item> items;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public LocalDateTime getStartTime() {
        return startTime;
    }

    public void setStartTime(LocalDateTime startTime) {
        this.startTime = startTime;
    }

    public LocalDateTime getEndTime() {
        return endTime;
    }

    public void setEndTime(LocalDateTime endTime) {
        this.endTime = endTime;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public List<Item> getItems() {
        return items;
    }

    public void setItems(List<Item> items) {
        this.items = items;
    }

    /** 单条明细：SKU + 促销价（必须低于 SKU 原价）。 */
    @Schema(description = "限时折扣明细")
    public static class Item {

        @Schema(description = "SKU ID", example = "1002")
        @NotNull(message = "请选择商品规格")
        private Long skuId;

        @Schema(description = "促销价（元），0.01 起且必须低于 SKU 原价", example = "1299.00")
        @NotNull(message = "请填写促销价")
        @DecimalMin(value = "0.01", message = "促销价至少 0.01 元")
        @Digits(integer = 8, fraction = 2, message = "促销价最多两位小数")
        private BigDecimal promoPrice;

        public Long getSkuId() {
            return skuId;
        }

        public void setSkuId(Long skuId) {
            this.skuId = skuId;
        }

        public BigDecimal getPromoPrice() {
            return promoPrice;
        }

        public void setPromoPrice(BigDecimal promoPrice) {
            this.promoPrice = promoPrice;
        }
    }
}
