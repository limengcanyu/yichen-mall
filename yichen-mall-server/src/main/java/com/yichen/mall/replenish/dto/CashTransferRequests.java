package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 账户间转账的请求体（M74）。
 *
 * <p>边界先在 DTO 拦一道（{@code code 400}），服务层管业务规则：金额必须 &gt; 0、最多两位小数、
 * 转出与转入不能是同一账户、两侧账户都必须存在且启用、转账日期不得晚于今天。
 */
public final class CashTransferRequests {

    private CashTransferRequests() {
    }

    /** 新建转账（本版不提供编辑：要改只能撤销后重登，账上留痕）。 */
    public record Save(
            @Schema(description = "转出账户 ID（必须存在且启用）", example = "1")
            @NotNull(message = "请选择转出账户") Long fromAccountId,
            @Schema(description = "转入账户 ID（必须存在且启用，且不能与转出相同）", example = "2")
            @NotNull(message = "请选择转入账户") Long toAccountId,
            @Schema(description = "转账金额（必须大于 0，最多两位小数）", example = "30000.00")
            @NotNull(message = "请填写转账金额")
            @Digits(integer = 12, fraction = 2, message = "转账金额最多两位小数")
            @DecimalMin(value = "0.01", message = "转账金额必须大于 0") BigDecimal amount,
            @Schema(description = "转账日期（不得晚于今天）", example = "2026-12-29")
            @NotNull(message = "请选择转账日期") LocalDate transferDate,
            @Schema(description = "经办人，最多 32 字", example = "张三")
            @Size(max = 32, message = "经办人最多 32 字") String handler,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 撤销转账：原因必填。 */
    public record Void(
            @Schema(description = "撤销原因，必填，最多 100 字", example = "日期登记错")
            @Size(max = 100, message = "撤销原因最多 100 字") String reason) {
    }
}
