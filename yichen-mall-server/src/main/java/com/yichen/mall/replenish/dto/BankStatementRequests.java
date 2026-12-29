package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 银行对账的写请求（M76）。
 *
 * <p>导入走 multipart（文件 + 账户 + 备注），没有 JSON body；只有「手工勾对」需要 body：
 * 一条银行行勾到哪条账内流水。锚点与 {@code AccountFlowRow} 同一套编码。
 */
public final class BankStatementRequests {

    private BankStatementRequests() {
    }

    /** 手工勾对：把某条银行行勾到一条账内流水（1:1）。 */
    public record Match(
            @Schema(description = "账内来源：1 回款 / 2 采购付款 / 3 费用 / 4 转账",
                    allowableValues = {"1", "2", "3", "4"}, example = "2")
            @NotNull(message = "请选择账内来源")
            @Min(value = 1, message = "请选择账内来源")
            @Max(value = 4, message = "请选择账内来源")
            Integer source,
            @Schema(description = "来源单据 ID（支付单 / 付款单 / 费用单 / 转账单）", example = "8")
            @NotNull(message = "请选择账内流水")
            Long refId) {
    }
}
