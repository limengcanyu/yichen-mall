package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 采购退货（M59）的请求体。数值边界在 DTO 先拦一道（{@code code 400}），
 * 服务层只处理业务规则（可退额度、到货行归属、状态门禁）。
 */
public final class PurchaseReturnRequests {

    private PurchaseReturnRequests() {
    }

    /** 一行退货：来源到货明细行 + 本次退件数。 */
    public record Item(
            @Schema(description = "来源到货明细行 ID", example = "31")
            @NotNull(message = "请选择要退的到货行") Long receiptItemId,
            @Schema(description = "本次退货件数，1~99999", example = "2")
            @NotNull(message = "请填写退货件数")
            @Min(value = 1, message = "退货件数至少 1 件")
            @Max(value = 99999, message = "退货件数过大") Integer returnQty) {
    }

    /** 建单：一张单只退一张补货单的拒收件。 */
    public record Create(
            @Schema(description = "来源补货单 ID", example = "12")
            @NotNull(message = "请选择补货单") Long orderId,
            @Schema(description = "退货原因，最多 100 字", example = "外观划痕，退回供应商")
            @NotBlank(message = "退货原因必填")
            @Size(max = 100, message = "退货原因最多 100 字") String reason,
            @Schema(description = "备注，最多 255 字") @Size(max = 255, message = "备注最多 255 字") String remark,
            @Schema(description = "退货明细，最多 50 行")
            @NotEmpty(message = "至少要退一行")
            @Size(max = 50, message = "一张单最多 50 行")
            @Valid List<Item> items) {
    }
}
