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

    // ---------------------------------------------------------------- M64 差异归因

    /** 原因字典新增 / 编辑：{@code code} 只在新增时生效，创建后不可改。 */
    public record ReasonSave(
            @Schema(description = "原因编码：大写字母/数字/下划线，2~32 位，创建后不可改", example = "LOST")
            @Size(max = 32, message = "原因编码最多 32 位") String code,
            @Schema(description = "原因名称，2~16 字", example = "丢失/短少")
            @Size(max = 16, message = "原因名称最多 16 字") String name,
            @Schema(description = "适用方向：1 盘盈 2 盘亏 3 两者，缺省 3", example = "2")
            @Min(value = 1, message = "适用方向只能是 1/2/3")
            @Max(value = 3, message = "适用方向只能是 1/2/3") Integer direction,
            @Schema(description = "排序，0~9999，缺省 10", example = "10")
            @Min(value = 0, message = "排序只能是 0~9999")
            @Max(value = 9999, message = "排序只能是 0~9999") Integer sortNo,
            @Schema(description = "备注，最多 255 字") @Size(max = 255, message = "备注最多 255 字") String remark) {
    }

    /** 字典启停。 */
    public record ReasonStatus(
            @Schema(description = "1 启用 0 停用", example = "1")
            @NotNull(message = "请选择启用状态")
            @Min(value = 0, message = "启用状态只能是 0/1")
            @Max(value = 1, message = "启用状态只能是 0/1") Integer enabled) {
    }

    /** 归因的一行：{@code reasonCode} 传空串 / null 表示清空归类。 */
    public record ItemReason(
            @Schema(description = "盘点明细行 ID", example = "12") @NotNull(message = "请选择盘点明细行") Long itemId,
            @Schema(description = "原因编码；空串 = 清空归类", example = "LOST")
            @Size(max = 32, message = "原因编码最多 32 位") String reasonCode) {
    }

    /** 批量归因（整批一个事务：任一行不合法整批回滚）。 */
    public record ReasonBatch(
            @NotEmpty(message = "请至少选择一行归因")
            @Size(max = 500, message = "一次最多归因 500 行")
            @Valid List<ItemReason> items) {
    }
}
