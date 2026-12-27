package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * 补货建议域的请求体（M55 建议与补货单 / M56 到货登记）。
 *
 * <p>数值边界都在 DTO 上先拦一道（{@code code 400}），服务层只处理业务规则
 * （例如「停用 SKU 不出建议」「同 SKU 不并排两张待下单」）。
 */
public final class ReplenishRequests {

    private ReplenishRequests() {
    }

    /** 单条规则（批量保存与单条修改共用；单条修改时 {@code skuId} 忽略）。 */
    public record RuleItem(
            @Schema(description = "SKU ID", example = "1010") Long skuId,
            @Schema(description = "安全库存，>=0", example = "5")
            @Min(value = 0, message = "安全库存不能为负数") Integer safetyStock,
            @Schema(description = "补货覆盖天数，1~90", example = "15")
            @Min(value = 1, message = "覆盖天数至少 1 天")
            @Max(value = 90, message = "覆盖天数最多 90 天") Integer coverDays,
            @Schema(description = "起订量，1~9999", example = "1")
            @Min(value = 1, message = "起订量至少 1")
            @Max(value = 9999, message = "起订量最多 9999") Integer minOrderQty,
            @Schema(description = "1 启用 0 停用，缺省启用", example = "1")
            @Min(value = 0, message = "启停只能是 0 或 1")
            @Max(value = 1, message = "启停只能是 0 或 1") Integer enabled,
            @Schema(description = "到货是否需质检（M58）：1 需检 0 免检，缺省免检", example = "0")
            @Min(value = 0, message = "到货质检只能是 0 或 1")
            @Max(value = 1, message = "到货质检只能是 0 或 1") Integer inspectRequired,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 批量保存：一次最多 50 条，按 {@code skuId} upsert。 */
    public record RuleBatch(
            @NotEmpty(message = "至少要有一条补货参数")
            @Size(max = 50, message = "一次最多保存 50 条补货参数")
            @Valid List<RuleItem> items) {
    }

    /** 单条修改：只改参数，不改 SKU 绑定。 */
    public record RuleUpdate(
            @Min(value = 0, message = "安全库存不能为负数") Integer safetyStock,
            @Min(value = 1, message = "覆盖天数至少 1 天")
            @Max(value = 90, message = "覆盖天数最多 90 天") Integer coverDays,
            @Min(value = 1, message = "起订量至少 1")
            @Max(value = 9999, message = "起订量最多 9999") Integer minOrderQty,
            @Min(value = 0, message = "到货质检只能是 0 或 1")
            @Max(value = 1, message = "到货质检只能是 0 或 1") Integer inspectRequired,
            @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 启停。 */
    public record Status(
            @NotNull(message = "启停不能为空")
            @Min(value = 0, message = "启停只能是 0 或 1")
            @Max(value = 1, message = "启停只能是 0 或 1") Integer enabled) {
    }

    /** 生成补货单：前端只表达「要补这些 SKU」，建议量由服务端重算。 */
    public record OrderCreate(
            @NotEmpty(message = "请至少选择一个 SKU")
            @Size(max = 200, message = "一次最多选择 200 个 SKU") List<Long> skuIds,
            @Schema(description = "销售窗口天数，1~90，缺省 30", example = "30")
            @Min(value = 1, message = "销售窗口至少 1 天")
            @Max(value = 90, message = "销售窗口最多 90 天") Integer salesDays,
            @Schema(description = "M69 承诺到货日（可选，yyyy-MM-dd；空=未约定交期，不参与准时率）",
                    example = "2027-01-10") LocalDate expectedDate,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /**
     * 标记已下单（M69 起可同时补填承诺到货日）。
     *
     * <p>{@code expectedDate} 只在创建时没填过的情况下生效：补货单一旦有了交期就不可改，
     * 否则历史准时率会随改交期悄悄变化（同 {@code origin_price} / {@code supplier_name} 的快照语义）。
     */
    public record OrderedRequest(
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark,
            @Schema(description = "M69 承诺到货日（创建时未填才允许补填，yyyy-MM-dd）", example = "2027-01-10")
            LocalDate expectedDate) {
    }

    /** 到货登记的一行：补货明细行 + 本次到货件数。 */
    public record ReceiptItem(
            @Schema(description = "补货明细行ID", example = "7")
            @NotNull(message = "请选择补货明细行") Long orderItemId,
            @Schema(description = "本次到货件数（实到，含拒收），1~99999", example = "10")
            @NotNull(message = "到货件数不能为空")
            @Min(value = 1, message = "到货件数至少 1")
            @Max(value = 99999, message = "到货件数过大") Integer arrivedQty,
            @Schema(description = "本次合格件数（M58，仅需检 SKU；免检 SKU 不得填写）", example = "8")
            @Min(value = 0, message = "合格件数不能为负数")
            @Max(value = 99999, message = "合格件数过大") Integer qualifiedQty,
            @Schema(description = "本次让步接收件数（M58，仅需检 SKU，缺省 0）", example = "1")
            @Min(value = 0, message = "让步接收件数不能为负数")
            @Max(value = 99999, message = "让步接收件数过大") Integer concededQty,
            @Schema(description = "本次拒收件数（M58，仅需检 SKU，缺省 0；不入库）", example = "1")
            @Min(value = 0, message = "拒收件数不能为负数")
            @Max(value = 99999, message = "拒收件数过大") Integer rejectedQty) {
    }

    /** 登记到货：一次最多 200 行，可只填部分明细（部分到货）。 */
    public record ReceiptCreate(
            @NotEmpty(message = "请至少填写一行到货")
            @Size(max = 200, message = "一次最多登记 200 行")
            @Valid List<ReceiptItem> items,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 备注（标记已下单 / 取消时带）。 */
    public record Remark(
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }
}
