package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 费用支出的请求体（M73）。
 *
 * <p>边界先在 DTO 拦一道（{@code code 400}），服务层管业务规则：金额必须 > 0、
 * 科目只能取 7 个内置值、账户必须存在且启用、费用日期不得超过今天。
 */
public final class ExpenseRequests {

    private ExpenseRequests() {
    }

    /** 新建 / 编辑共用（编辑只允许改有效单：已撤销的行不可再编辑）。 */
    public record Save(
            @Schema(description = "科目：1 房租 / 2 水电 / 3 工资 / 4 物流 / 5 办公 / 6 营销 / 9 其他",
                    allowableValues = {"1", "2", "3", "4", "5", "6", "9"}, example = "1")
            @NotNull(message = "请选择费用科目") Integer category,
            @Schema(description = "支出金额（必须大于 0，最多两位小数）", example = "3000.00")
            @NotNull(message = "请填写支出金额")
            @Digits(integer = 12, fraction = 2, message = "支出金额最多两位小数")
            @DecimalMin(value = "0.01", message = "支出金额必须大于 0") BigDecimal amount,
            @Schema(description = "支出账户 ID（必须存在且启用）", example = "1")
            @NotNull(message = "请选择支出账户") Long accountId,
            @Schema(description = "费用发生日期（不得晚于今天）", example = "2026-12-01")
            @NotNull(message = "请选择费用发生日期") LocalDate expenseDate,
            @Schema(description = "经办人，最多 32 字", example = "张三")
            @Size(max = 32, message = "经办人最多 32 字") String handler,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 撤销费用：原因必填。 */
    public record Void(
            @Schema(description = "撤销原因，必填，最多 100 字", example = "金额登记错")
            @Size(max = 100, message = "撤销原因最多 100 字") String reason) {
    }
}
