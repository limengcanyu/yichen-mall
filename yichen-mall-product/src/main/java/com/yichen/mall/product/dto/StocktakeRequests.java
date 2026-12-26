package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 库存盘点单的请求体（M62）。
 *
 * <p>数值与长度边界先在 DTO 拦一道（{@code code 400}），业务规则
 * （「分类要给分类 ID」「每行都要有实盘」「只有盘点中能改数」）在服务层。
 */
public final class StocktakeRequests {

    private StocktakeRequests() {
    }

    /** 建单：选范围 → 生成账面快照。 */
    public record Create(
            @Schema(description = "盘点名称，2~64 字", example = "12 月全仓盘点")
            @Size(max = 64, message = "盘点名称最多 64 字") String name,
            @Schema(description = "范围：1 全量 2 按分类 3 手工选，缺省 1", example = "1")
            @Min(value = 1, message = "盘点范围只能是 1/2/3")
            @Max(value = 3, message = "盘点范围只能是 1/2/3") Integer scope,
            @Schema(description = "分类 ID（scope=2 必填，含子分类）", example = "3") Long categoryId,
            @Schema(description = "SKU ID 列表（scope=3 必填，1~500 个）") @Size(max = 500, message = "一次最多选择 500 个 SKU")
            List<Long> skuIds,
            @Schema(description = "备注，最多 255 字") @Size(max = 255, message = "备注最多 255 字") String remark) {
    }

    /** 填实盘的一行。 */
    public record CountItem(
            @Schema(description = "盘点明细行 ID", example = "12") @NotNull(message = "请选择盘点明细行") Long itemId,
            @Schema(description = "实盘件数，0~999999", example = "18")
            @NotNull(message = "实盘件数不能为空")
            @Min(value = 0, message = "实盘件数不能为负数")
            @Max(value = 999999, message = "实盘件数过大") Integer countedQty,
            @Schema(description = "差异原因，最多 100 字") @Size(max = 100, message = "差异原因最多 100 字") String reason) {
    }

    /** 批量保存实盘（可多次保存，只覆盖传进来的行）。 */
    public record CountBatch(
            @NotEmpty(message = "请至少填写一行实盘")
            @Size(max = 2000, message = "一次最多保存 2000 行实盘")
            @Valid List<CountItem> items) {
    }
}
