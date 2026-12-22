package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.AfterSaleApplyRequest;
import com.yichen.mall.trade.dto.DiffPayRequest;
import com.yichen.mall.trade.dto.RefundApplyRequest;
import com.yichen.mall.trade.dto.RefundReturnRequest;
import com.yichen.mall.trade.service.RefundDiffPayService;
import com.yichen.mall.trade.service.RefundService;
import com.yichen.mall.trade.service.ReturnTraceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 买家售后接口。
 *
 * <p>两条申请入口：按明细（单品/部分数量，可选仅退款或退货退款）与整单快捷入口。
 * 一张订单同一时刻只允许一张进行中的售后单（待审核 / 待买家退货 / 待商家收货）。
 */
@RestController
@Tag(name = "买家-售后", description = "单品退款与退货退款：申请、查询、撤销、填写退货物流（会员与游客通用，按 userId 隔离）")
public class RefundController {

    private final RefundService refundService;
    private final RefundDiffPayService refundDiffPayService;
    private final ReturnTraceService returnTraceService;

    public RefundController(RefundService refundService,
                            RefundDiffPayService refundDiffPayService,
                            ReturnTraceService returnTraceService) {
        this.refundService = refundService;
        this.refundDiffPayService = refundDiffPayService;
        this.returnTraceService = returnTraceService;
    }

    @PostMapping("/api/orders/{id}/refunds")
    @Operation(summary = "按明细申请售后",
            description = "可申请状态：已支付 / 已发货 / 已完成。售后类型 1 仅退款、2 退货退款；"
                    + "未发货订单只能选仅退款。金额由服务端按「成交单价 × 数量」求和，"
                    + "不接受前端传金额；数量不得超过该明细可退数量（已退款的数量会被扣减）。"
                    + "申请覆盖全部剩余明细时订单转「退款中」(5)，部分申请不改订单状态。"
                    + "已有进行中的售后单时返回业务错误。")
    public R<Map<String, Object>> applyByItems(
            @Parameter(description = "订单 ID", example = "100") @PathVariable Long id,
            @Valid @RequestBody AfterSaleApplyRequest request) {
        return R.ok(refundService.applyByItems(LoginContext.getUserId(), id, request));
    }

    @PostMapping("/api/orders/{id}/refund")
    @Operation(summary = "申请整单退款",
            description = "整单退款快捷入口，等价于「全部明细 + 仅退款」。可申请状态：已支付 / 已发货 / 已完成；"
                    + "金额恒等于订单实付金额，由服务端取值；申请成功后订单状态变为「退款中」(5)。")
    public R<Map<String, Object>> apply(
            @Parameter(description = "订单 ID", example = "100") @PathVariable Long id,
            @Valid @RequestBody RefundApplyRequest request) {
        return R.ok(refundService.apply(LoginContext.getUserId(), id, request));
    }

    @GetMapping("/api/orders/{id}/refunds")
    @Operation(summary = "查询订单的全部售后记录",
            description = "按申请时间倒序，含每条售后单的明细（商品名、单价、数量、小计）与退货物流。")
    public R<List<Map<String, Object>>> listByOrder(
            @Parameter(description = "订单 ID", example = "100") @PathVariable Long id) {
        return R.ok(refundService.listByOrder(LoginContext.getUserId(), id));
    }

    @GetMapping("/api/orders/{id}/refund")
    @Operation(summary = "查询订单最近一条售后单",
            description = "兼容旧版单条查询；从未申请过时 data 为 null。")
    public R<Map<String, Object>> detailByOrder(
            @Parameter(description = "订单 ID", example = "100") @PathVariable Long id) {
        return R.ok(refundService.detailByOrder(LoginContext.getUserId(), id));
    }

    @PutMapping("/api/refunds/{id}/cancel")
    @Operation(summary = "撤销售后申请",
            description = "待审核、待买家退货可撤销；待商家收货（货已寄出）不可撤销，需联系商家。"
                    + "撤销后释放订单退款额度：整单售后会回退到申请前状态，部分售后不改订单状态。")
    public R<Void> cancel(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        refundService.cancel(LoginContext.getUserId(), id);
        return R.ok();
    }

    @GetMapping("/api/refunds/{id}/diff-pay")
    @Operation(summary = "查询换货补款",
            description = "换到更贵规格且商家已收货时（8 待买家补款）返回补款单状态与截止时间；"
                    + "未发起过补款时 data 为 null。")
    public R<Map<String, Object>> diffPayStatus(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        return R.ok(refundDiffPayService.status(LoginContext.getUserId(), id));
    }

    @PostMapping("/api/refunds/{id}/diff-pay")
    @Operation(summary = "发起换货补款",
            description = "仅「8 待买家补款」的换货单可用；金额取售后单快照，不接受前端传金额。"
                    + "同一售后单重复调用复用待支付补款单，不重复建单。返回补款单号与渠道唤起参数。")
    public R<Map<String, Object>> createDiffPay(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody DiffPayRequest request) {
        return R.ok(refundDiffPayService.create(LoginContext.getUserId(), id,
                request.getChannel()));
    }

    @PostMapping("/api/refunds/{id}/diff-pay/{payNo}/confirm")
    @Operation(summary = "确认换货补款（模拟渠道）",
            description = "用户侧确认本人补款单；到账后售后单从「待买家补款」(8) 转「待商家补发」(6)。"
                    + "重复确认幂等，不会重复到账。")
    public R<Void> confirmDiffPay(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "补款单号") @PathVariable String payNo) {
        refundDiffPayService.confirmByUser(LoginContext.getUserId(), id, payNo,
                "{\"payNo\":\"" + payNo + "\",\"source\":\"manual-confirm\"}");
        return R.ok();
    }

    @PutMapping("/api/refunds/{id}/return")
    @Operation(summary = "填写退货物流",
            description = "退货退款审核通过（4 待买家退货）后填写物流公司与运单号，"
                    + "提交后转「待商家收货」(5)，等待商家验货确认后自动退款。")
    public R<Void> returnShip(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody RefundReturnRequest request) {
        refundService.returnShip(LoginContext.getUserId(), id, request);
        return R.ok();
    }

    @GetMapping("/api/refunds/{id}/return-traces")
    @Operation(summary = "查看退货物流轨迹",
            description = "查询本人售后单寄回商品的包裹轨迹（仅退货退款与换货、且已填退货单号时有节点）。"
                    + "读时懒同步：距上次同步超过 refresh-minutes（默认 10 分钟）才拉渠道；"
                    + "商家已收货后不再拉取。无单号或无寄出时间时返回空节点与提示文案，不报错。")
    public R<Map<String, Object>> returnTraces(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        return R.ok(returnTraceService.buyerTraces(LoginContext.getUserId(), id));
    }
}
