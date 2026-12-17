package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 调整 SKU 可售库存。
 *
 * <p>{@code mode=SET} 表示盘点式覆盖为新值；{@code mode=DELTA} 表示补货/纠错式增减，
 * 结果不得为负。两种模式都只动可用库存 {@code stock}，不动锁定库存。
 */
@Schema(name = "SkuStockRequest", description = "调整 SKU 可售库存的请求体")
public class SkuStockRequest {

    public static final String MODE_SET = "SET";
    public static final String MODE_DELTA = "DELTA";

    @Schema(description = "SET=盘点覆盖为绝对值；DELTA=增减量", allowableValues = {"SET", "DELTA"},
            example = "DELTA", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "库存调整模式不能为空")
    @Pattern(regexp = "SET|DELTA", message = "库存调整模式只能是 SET 或 DELTA")
    private String mode;

    /** SET 时为新的绝对库存（≥0）；DELTA 时为增减量，可为负；下限由服务端按模式校验 */
    @Schema(description = "SET 时为新的绝对库存（≥0）；DELTA 时为增减量，可为负", example = "10",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "库存值不能为空")
    private Integer value;

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public Integer getValue() {
        return value;
    }

    public void setValue(Integer value) {
        this.value = value;
    }
}
