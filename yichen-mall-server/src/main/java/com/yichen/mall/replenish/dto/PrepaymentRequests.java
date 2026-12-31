package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 预付登记的请求体（M84）。
 *
 * <p>金额边界先在 DTO 拦一道（{@code code 400}）：{@code > 0}、最多两位小数、整数位 ≤8。
 * 超两位小数<b>直接拒、不四舍五入</b>——四舍五入等于替用户改了金额（同 M61 成本价口径）。
 * 业务规则（日期不晚于今天、落在已结账期、账户必须启用）放服务层。
 */
public final class PrepaymentRequests {

    private PrepaymentRequests() {
    }

    /** 登记预付：一张预付单只对一家供应商，钱在登记这一刻就已经从账户出去了。 */
    public record Create(
            @Schema(description = "供应商 ID", example = "1")
            @NotNull(message = "请选择供应商") Long supplierId,
            @Schema(description = "预付金额：> 0，最多两位小数", example = "2000.00")
            @NotNull(message = "请填写预付金额")
            @DecimalMin(value = "0.01", message = "预付金额必须大于 0")
            @Digits(integer = 8, fraction = 2, message = "预付金额最多两位小数，整数位不超过 8 位")
            BigDecimal amount,
            @Schema(description = "付款业务日期：不晚于今天（格式 yyyy-MM-dd）", example = "2026-12-31")
            @NotNull(message = "请选择付款日期") LocalDate payDate,
            @Schema(description = "资金账户 ID（可选）：只接受启用账户，登记后落账户名称快照；"
                    + "不传 = 未归户（该笔不计入任何账户余额）", example = "1")
            Long accountId,
            @Schema(description = "付款方式：1 银行转账 / 2 现金 / 3 其它", allowableValues = {"1", "2", "3"},
                    example = "1")
            @NotNull(message = "请选择付款方式")
            @Min(value = 1, message = "付款方式只能是 1 / 2 / 3")
            @Max(value = 3, message = "付款方式只能是 1 / 2 / 3") Integer method,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 作废：只有从未被冲抵过的预付单可以作废，原因必填。 */
    public record Void(
            @Schema(description = "作废原因，最多 100 字", example = "供应商退回预付款")
            @NotBlank(message = "请填写作废原因")
            @Size(max = 100, message = "作废原因最多 100 字") String reason) {
    }
}
