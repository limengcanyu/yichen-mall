package com.yichen.mall.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 供应商主数据的请求体（M57）。
 *
 * <p>字段边界先在 DTO 拦一道（{@code code 400}），服务层只管业务规则：
 * 编码格式与保留号段、同店重名、创建后不可改码。
 */
public final class SupplierRequest {

    private SupplierRequest() {
    }

    /** 新建：{@code code} 留空则按 id 生成 {@code SUP0001}。 */
    public record Create(
            @Schema(description = "供应商编码：留空自动生成 SUP{id:04d}；不得占用 SUP+数字 自动号段",
                    example = "GYS-SH-01") @Size(max = 32, message = "供应商编码最多 32 位") String code,
            @Schema(description = "供应商名称，2~64 字，同店唯一", example = "华东数码供应链")
            @NotBlank(message = "供应商名称不能为空")
            @Size(min = 2, max = 64, message = "供应商名称 2~64 字") String name,
            @Schema(description = "联系人，最多 32 字", example = "陈立")
            @Size(max = 32, message = "联系人最多 32 字") String contact,
            @Schema(description = "电话，5~20 位数字/加号/中划线/空格", example = "021-55660011")
            @Pattern(regexp = "^[0-9+\\- ]{5,20}$", message = "电话格式不正确（5~20 位数字、加号、中划线或空格）")
            String phone,
            @Schema(description = "地址，最多 256 字", example = "上海市徐汇区漕溪北路 88 号")
            @Size(max = 256, message = "地址最多 256 字") String address,
            @Schema(description = "账期天数（M71）：0 现结、1~365 天；留空按 30 天", example = "30")
            @Min(value = 0, message = "账期只能是 0~365 天")
            @Max(value = 365, message = "账期只能是 0~365 天") Integer paymentDays,
            @Schema(description = "见票付款（M79）：true 时付款登记只能冲销已开票（不含税）的金额；留空按关闭",
                    example = "false") Boolean payRequiresInvoice,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 编辑：编码不可改，其余字段为「传了就改、null 不动」之外的全量语义（表单是全量提交）。 */
    public record Update(
            @Schema(description = "供应商名称，2~64 字，同店唯一", example = "华东数码供应链")
            @NotBlank(message = "供应商名称不能为空")
            @Size(min = 2, max = 64, message = "供应商名称 2~64 字") String name,
            @Schema(description = "联系人，最多 32 字") @Size(max = 32, message = "联系人最多 32 字") String contact,
            @Schema(description = "电话，5~20 位数字/加号/中划线/空格")
            @Pattern(regexp = "^[0-9+\\- ]{5,20}$", message = "电话格式不正确（5~20 位数字、加号、中划线或空格）")
            String phone,
            @Schema(description = "地址，最多 256 字") @Size(max = 256, message = "地址最多 256 字") String address,
            @Schema(description = "账期天数（M71）：0 现结、1~365 天；留空按 30 天（只影响之后新增的到货单）",
                    example = "15")
            @Min(value = 0, message = "账期只能是 0~365 天")
            @Max(value = 365, message = "账期只能是 0~365 天") Integer paymentDays,
            @Schema(description = "见票付款（M79）：true 时付款登记只能冲销已开票（不含税）的金额；留空按关闭",
                    example = "false") Boolean payRequiresInvoice,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 启停。 */
    public record Status(
            @Schema(description = "1 启用 0 停用", example = "1")
            @NotNull(message = "启停不能为空")
            @Min(value = 0, message = "启停只能是 0 或 1")
            @Max(value = 1, message = "启停只能是 0 或 1") Integer enabled) {
    }
}
