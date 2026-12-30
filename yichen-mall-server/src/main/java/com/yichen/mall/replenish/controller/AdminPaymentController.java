package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.replenish.dto.PaymentRequests;
import com.yichen.mall.replenish.dto.PaymentViews;
import com.yichen.mall.replenish.service.PurchasePaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端付款登记（M71，仅 ADMIN）。
 *
 * <p>一次付款可以冲多张到货单（同一供应商），付款单金额由服务端按明细重算。
 * <b>不改库存、不写库存流水</b>：付款是纯财务动作，货早在到货时就入库了。
 */
@Tag(name = "管理端付款登记", description = "登记付款（一单冲多张应付）、付款记录、撤销付款")
@RestController
@RequestMapping("/api/admin/payments")
public class AdminPaymentController {

    private final PurchasePaymentService paymentService;

    public AdminPaymentController(PurchasePaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @Operation(summary = "付款记录",
            description = "按付款时间倒序；每行带冲销明细（冲了哪几张到货单、各多少）。"
                    + "默认含已撤销的付款单（status 1），金额统计只算有效的。"
                    + "keyword 同时匹配付款单号与供应商名。")
    @GetMapping
    public R<PageResult<PaymentViews.View>> list(
            @Parameter(description = "供应商 ID", example = "1") @RequestParam(required = false) Long supplierId,
            @Parameter(description = "关键词：付款单号或供应商名，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~100", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(paymentService.list(supplierId, keyword, pageNo, pageSize));
    }

    @Operation(summary = "登记付款（M80 起按票冲销）",
            description = "冲销明细 1~50 行；开启见票付款的供应商每行必须带 invoiceId（该票已开在本到货单上），"
                    + "未开启的必须不带，混传直接拒绝。同一「票 × 到货单」只能出现一次（未开启时同一到货单只能一次）。"
                    + "两层上限取小：票级「票额 − 该票对本单已付」与单级「min(应付, 已开票) − 已付」，"
                    + "超额给可付金额与「票额 / 该票已付 / 本次最多可付」。到货单必须属于所选供应商，"
                    + "未指定供应商的到货单不能付款；金额待补（有入库行缺成本价）的到货单禁止付款。"
                    + "付款时间不晚于当前时间。不改库存、不写库存流水，已付只认 status=0 的付款单。")
    @PostMapping
    public R<PaymentViews.CreateResult> create(@Valid @RequestBody PaymentRequests.Create request) {
        return R.ok(paymentService.create(request, operator()));
    }

    @Operation(summary = "撤销付款",
            description = "0 有效 → 1 已撤销，写撤销时间与原因；冲销明细保留，已付金额随状态过滤自动回落。"
                    + "重复撤销幂等返回当前单。")
    @PostMapping("/{id}/void")
    public R<PaymentViews.View> voidPayment(
            @Parameter(description = "付款单 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PaymentRequests.Void request) {
        return R.ok(paymentService.voidPayment(id, request));
    }

    /** 操作人记到付款单上；拿不到登录名时落 system。 */
    private static String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null || user.username() == null || user.username().isBlank()) {
            return "system";
        }
        return user.username();
    }
}
