package com.yichen.mall.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 订单开票的请求体（M78）。
 *
 * <p>字段边界先在 DTO 拦一道（{@code code 400}），服务层只管业务规则：
 * 抬头类型与发票类型的组合、税号格式、订单状态、可开票金额、同单有效申请唯一。
 */
public final class OrderInvoiceRequests {

    private OrderInvoiceRequests() {
    }

    /** 买家申请开票。金额不由前端传：服务端按订单实付净额重算并快照。 */
    public record Apply(
            @Schema(description = "抬头类型：1 个人 / 2 企业", allowableValues = {"1", "2"}, example = "2")
            @NotNull(message = "请选择抬头类型") Integer titleType,
            @Schema(description = "发票抬头：个人填姓名或「个人」，企业填公司全称", example = "北京易宸科技有限公司")
            @NotBlank(message = "请填写发票抬头")
            @Size(max = 64, message = "发票抬头最多 64 字") String title,
            @Schema(description = "税号：企业必填（15~20 位大写字母数字），个人必须为空", example = "91110108MA01ABCD2X")
            @Size(max = 32, message = "税号最多 32 字") String taxNo,
            @Schema(description = "电子发票接收邮箱", example = "finance@yichen.dev")
            @NotBlank(message = "请填写接收邮箱")
            @Size(max = 128, message = "邮箱最多 128 字")
            @Email(message = "邮箱格式不正确") String email,
            @Schema(description = "发票类型：1 电子普通发票 / 2 增值税专用发票（专票只对企业开放）",
                    allowableValues = {"1", "2"}, example = "1")
            @NotNull(message = "请选择发票类型") Integer invoiceType,
            @Schema(description = "备注，最多 200 字") @Size(max = 200, message = "备注最多 200 字") String remark) {
    }

    /** 管理端开票：填真实发票号与开票日期，可补 PDF 链接。 */
    public record Issue(
            @Schema(description = "真实发票号（税控/电子发票平台出具的号码）", example = "24412000000123456789")
            @NotBlank(message = "请填写发票号")
            @Size(max = 64, message = "发票号最多 64 字") String invoiceNo,
            @Schema(description = "发票类型（可在此处纠正买家选错）：1 电子普票 / 2 专票；不传沿用申请时的值",
                    allowableValues = {"1", "2"}, example = "1") Integer invoiceType,
            @Schema(description = "开票日期（yyyy-MM-dd，不晚于今天；不传取今天）", example = "2026-12-30")
            String issuedAt,
            @Schema(description = "电子发票 PDF / OFD 链接，可空，≤512 字",
                    example = "https://files.yichen.dev/invoice/FP202612300001.pdf")
            @Size(max = 512, message = "发票链接最多 512 字") String invoiceUrl) {
    }

    /** 管理端驳回：原因必填。 */
    public record Reject(
            @Schema(description = "驳回原因（2~100 字，会展示给买家）", example = "抬头与税号不一致，请核对后重新申请")
            @NotBlank(message = "请填写驳回原因")
            @Size(min = 2, max = 100, message = "驳回原因 2~100 字") String reason) {
    }

    /**
     * 管理端登记红冲（M81）：金额上限（可红冲余额）不在 DTO 上写死，由服务层按订单退款与已红冲现算。
     *
     * <p>{@code redDate} 收 {@code String} 自解析：用 {@code LocalDate} 绑定时非法值会被兜底成
     * HTTP 500「系统繁忙」（M60 的踩坑），这里宁可自己解析给中文文案。
     */
    public record Red(
            @Schema(description = "本次红冲金额（>0、最多 2 位小数、不超过可红冲余额）", example = "200.00")
            @NotNull(message = "请填写红冲金额")
            @DecimalMin(value = "0.01", message = "红冲金额必须大于 0")
            @Digits(integer = 12, fraction = 2, message = "红冲金额最多 2 位小数") BigDecimal amount,
            @Schema(description = "红字发票号（税控系统出具，2~64 字）", example = "24412000000987654321")
            @NotBlank(message = "请填写红字发票号")
            @Size(min = 2, max = 64, message = "红字发票号 2~64 字") String redInvoiceNo,
            @Schema(description = "红冲日期（yyyy-MM-dd，不晚于今天；不传取今天）", example = "2026-12-30")
            String redDate,
            @Schema(description = "红冲原因（2~100 字，会留在红冲记录里）", example = "订单部分退款 200 元")
            @NotBlank(message = "请填写红冲原因")
            @Size(min = 2, max = 100, message = "红冲原因 2~100 字") String reason) {
    }
}
