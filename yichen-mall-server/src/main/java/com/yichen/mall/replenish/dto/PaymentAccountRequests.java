package com.yichen.mall.replenish.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 付款账户的请求体（M72）。
 *
 * <p>边界先在 DTO 拦一道（{@code code 400}），服务层管业务规则：名称唯一、银行必填开户行、
 * 编码不得占用 {@code AC+数字} 自动号段、期初日期不得晚于今天。
 */
public final class PaymentAccountRequests {

    private PaymentAccountRequests() {
    }

    /**
     * 建 / 改账户共用：编码只在<b>新建</b>时可填（留空自动 {@code AC0001}），编辑一律忽略（建后不可改）。
     */
    public record Save(
            @Schema(description = "账户编码（可选）：留空自动生成 AC+4 位；手填需 2~32 位大写字母/数字/_/-，"
                    + "且不得占用 AC+数字 自动号段；建后不可改", example = "AC0001")
            @Size(max = 32, message = "账户编码最多 32 字")
            @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9_-]{1,31}$", message = "账户编码只能用字母、数字、下划线和短横线")
            String code,
            @Schema(description = "账户名称（同店唯一）", example = "招商银行基本户")
            @NotBlank(message = "请填写账户名称")
            @Size(max = 64, message = "账户名称最多 64 字") String name,
            @Schema(description = "类型：1 银行 / 2 现金 / 3 第三方", allowableValues = {"1", "2", "3"},
                    example = "1")
            @NotNull(message = "请选择账户类型")
            @Min(value = 1, message = "账户类型只能是 1 / 2 / 3")
            @Max(value = 3, message = "账户类型只能是 1 / 2 / 3") Integer type,
            @Schema(description = "开户行（类型=1 银行时必填）", example = "招商银行上海分行")
            @Size(max = 64, message = "开户行最多 64 字") String bankName,
            @Schema(description = "账号/卡号（明文存，接口只回末四位）", example = "6225880012345678")
            @Size(max = 64, message = "账号最多 64 字") String accountNo,
            @Schema(description = "绑定收款渠道：mock / wechat / alipay，留空 = 不接收回款（同店一渠道最多一个账户）",
                    allowableValues = {"mock", "wechat", "alipay"}, example = "wechat")
            @Size(max = 16, message = "渠道编码最多 16 字") String channelCode,
            @Schema(description = "期初余额：允许负数，最多两位小数（超两位直接拒绝，不四舍五入）",
                    example = "50000.00")
            @Digits(integer = 12, fraction = 2, message = "期初余额最多两位小数")
            @DecimalMin(value = "-99999999.99", message = "期初余额不能小于 -99999999.99")
            BigDecimal openingBalance,
            @Schema(description = "期初日期（不得晚于今天），流水区间默认左界", example = "2026-01-01")
            LocalDate openingDate,
            @Schema(description = "排序：0~9999", example = "10")
            @Min(value = 0, message = "排序不能小于 0")
            @Max(value = 9999, message = "排序不能大于 9999") Integer sortNo,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 启停账户。 */
    public record Status(
            @Schema(description = "状态：1 启用 / 2 停用（停用不影响历史付款与余额）",
                    allowableValues = {"1", "2"}, example = "2")
            @NotNull(message = "请选择状态")
            @Min(value = 1, message = "状态只能是 1 / 2")
            @Max(value = 2, message = "状态只能是 1 / 2") Integer status) {
    }
}
