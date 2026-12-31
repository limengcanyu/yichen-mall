package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 付款登记的请求体（M71）。
 *
 * <p>字段边界先在 DTO 拦一道（{@code code 400}），服务层只管业务规则：
 * 同一到货单重复出现、超额、到货单不属于该供应商、到货单金额待补。
 */
public final class PaymentRequests {

    private PaymentRequests() {
    }

    /** 登记付款：一张付款单只对一家供应商，{@code items} 逐张到货单冲销。 */
    public record Create(
            @Schema(description = "供应商 ID（所有明细必须属于该供应商）", example = "1")
            @NotNull(message = "请选择供应商") Long supplierId,
            @Schema(description = "付款时间：不晚于今天，可回填过去（格式 yyyy-MM-ddTHH:mm:ss）",
                    example = "2026-12-26T15:00:00")
            @NotNull(message = "请填写付款时间") LocalDateTime paidAt,
            @Schema(description = "付款方式：1 银行转账 / 2 现金 / 3 其它", allowableValues = {"1", "2", "3"},
                    example = "1")
            @NotNull(message = "请选择付款方式")
            @Min(value = 1, message = "付款方式只能是 1 / 2 / 3")
            @Max(value = 3, message = "付款方式只能是 1 / 2 / 3") Integer method,
            @Schema(description = "付款账户 ID（可选，M72）：只接受启用账户，登记后落账户名称快照；"
                    + "不传 = 未指定账户（该笔不计入任何账户余额）", example = "1")
            Long accountId,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark,
            @Schema(description = "用来冲抵的预付单 ID（M84，可选）：必须属于该供应商且仍有余额。"
                    + "与 prepaidAmount 必须同时给或同时不给", example = "5")
            Long prepaymentId,
            @Schema(description = "本次用预付冲抵的金额（M84）：冲抵部分不产生新的资金流出，"
                    + "现金支出 = 付款总额 − 冲抵额；不得超过预付余额与本次付款总额", example = "600.00")
            @DecimalMin(value = "0.01", message = "冲抵金额必须大于 0")
            @Digits(integer = 8, fraction = 2, message = "冲抵金额最多两位小数")
            BigDecimal prepaidAmount,
            @Schema(description = "冲销明细：1~50 行，同一到货单只能出现一次")
            @NotEmpty(message = "请至少选择一张应付")
            @Size(max = 50, message = "一次最多冲销 50 张应付")
            @Valid List<Item> items) {

        /** 兼容构造（M84 前的老签名，不带预付冲抵）：新调用请用主构造器并显式传两个 null。 */
        public Create(Long supplierId, LocalDateTime paidAt, Integer method, Long accountId, String remark,
                      List<Item> items) {
            this(supplierId, paidAt, method, accountId, remark, null, null, items);
        }
    }

    /**
     * 一行冲销：冲哪张到货单（M80 起见票付款还要指定哪张票）、这次付多少。
     *
     * <p>供应商开启见票付款时 {@code invoiceId} 必填、未开启时必须为空，由服务层校验
     * （DTO 管不了「取决于另一张表」的条件）。
     */
    public record Item(
            @Schema(description = "到货单 ID（应付主键）", example = "31")
            @NotNull(message = "请选择到货单") Long receiptId,
            @Schema(description = "冲销的采购发票 ID（M80）：供应商开启见票付款时必填，否则必须为空",
                    example = "3") Long invoiceId,
            @Schema(description = "本次冲销金额（0.01 ~ 该单未付额，最多两位小数）", example = "600.00")
            @NotNull(message = "请填写本次付款金额")
            @DecimalMin(value = "0.01", message = "本次付款金额必须大于 0")
            @Digits(integer = 12, fraction = 2, message = "金额最多两位小数")
            BigDecimal amount) {
    }

    /** 撤销付款。 */
    public record Void(
            @Schema(description = "撤销原因，1~100 字", example = "重复登记")
            @NotBlank(message = "请填写撤销原因")
            @Size(max = 100, message = "撤销原因最多 100 字") String reason) {
    }
}
