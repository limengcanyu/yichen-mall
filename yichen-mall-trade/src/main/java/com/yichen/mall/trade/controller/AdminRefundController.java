package com.yichen.mall.trade.controller;

import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.trade.dto.BatchRefundRejectRequest;
import com.yichen.mall.trade.dto.BatchRefundRequest;
import com.yichen.mall.trade.dto.BatchRefundResult;
import com.yichen.mall.trade.dto.DiffPayOfflineRequest;
import com.yichen.mall.trade.dto.RefundRejectRequest;
import com.yichen.mall.trade.dto.RefundReturnRequest;
import com.yichen.mall.trade.service.AfterSaleCloseService;
import com.yichen.mall.trade.service.BatchRefundService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端售后审核接口。
 */
@RestController
@RequestMapping("/api/admin/refunds")
@Tag(name = "管理端-售后审核", description = "售后单列表与详情、同意/拒绝、确认收货、换货补发、批量同意/拒绝/收货、"
            + "待买家退货超时关闭（仅 ADMIN）")
public class AdminRefundController {

    private final RefundService refundService;
    private final RefundDiffPayService refundDiffPayService;
    private final ReturnTraceService returnTraceService;
    private final BatchRefundService batchRefundService;
    private final AfterSaleCloseService afterSaleCloseService;

    public AdminRefundController(RefundService refundService,
                                 RefundDiffPayService refundDiffPayService,
                                 ReturnTraceService returnTraceService,
                                 BatchRefundService batchRefundService,
                                 AfterSaleCloseService afterSaleCloseService) {
        this.refundService = refundService;
        this.refundDiffPayService = refundDiffPayService;
        this.returnTraceService = returnTraceService;
        this.batchRefundService = batchRefundService;
        this.afterSaleCloseService = afterSaleCloseService;
    }

    @GetMapping
    @Operation(summary = "售后单列表",
            description = "按 id 倒序分页；status 取 0 待审核 / 1 已退款 / 2 已拒绝 / 3 已撤销 / "
                    + "4 待买家退货 / 5 待商家收货 / 6 待商家补发 / 7 换货完成 / 8 待买家补款 / "
                    + "9 已超时关闭（待买家退货超时由任务或手动清理关闭，M86）；"
                    + "type 取 1 仅退款 / 2 退货退款 / 3 换货；orderNo 支持模糊匹配；"
                    + "reasonCode 为售后原因编码，传 UNCLASSIFIED 只看历史自由文本单。")
    public R<PageResult<Map<String, Object>>> page(
            @Parameter(description = "售后单状态，空为全部", example = "0")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "售后类型 1 仅退款 / 2 退货退款 / 3 换货，空为全部", example = "1")
            @RequestParam(required = false) Integer type,
            @Parameter(description = "订单号（模糊）") @RequestParam(required = false) String orderNo,
            @Parameter(description = "售后原因编码；UNCLASSIFIED 表示历史自由文本单")
            @RequestParam(required = false) String reasonCode,
            @RequestParam(defaultValue = "1") long pageNo,
            @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(refundService.adminPage(status, type, orderNo, reasonCode, pageNo, pageSize));
    }

    @GetMapping("/summary")
    @Operation(summary = "售后区间汇总",
            description = "按 apply_time 左闭右开 [start, end) 聚合：总量（单数/件数/金额）、"
                    + "按类型（1 仅退款 / 2 退货退款 / 3 换货）、按原因 Top 10（其余合并为「其他 N 类」）"
                    + "与未分类（reason_code 为空的历史单）；占比按件数、1 位小数，汇总不随列表筛选变化。")
    public R<Map<String, Object>> summary(
            @Parameter(description = "统计区间天数：1 / 7 / 30，非法回落 7", example = "30")
            @RequestParam(required = false) Integer days) {
        return R.ok(refundService.summary(days));
    }

    @GetMapping("/{id}")
    @Operation(summary = "售后单详情",
            description = "单头 + 明细（商品名、单价、数量、小计）+ 退货物流（公司、运单号、寄回与收货时间）"
                    + "+ 换货补发物流（公司、运单号、补发时间）。")
    public R<Map<String, Object>> detail(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        return R.ok(refundService.adminDetail(id));
    }

    @PostMapping("/{id}/diff-pay/offline")
    @Operation(summary = "标记线下已收补款",
            description = "仅「8 待买家补款」可用：买家通过转账/现金等方式补款后，商家填备注确认，"
                    + "售后单转「待商家补发」(6) 并记补款时间；不会重复到账。")
    public R<Void> offlineDiffPay(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody DiffPayOfflineRequest request) {
        refundDiffPayService.offline(id, request.getNote(), operator());
        return R.ok();
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "同意售后",
            description = "仅退款：渠道退款 → 按明细回补库存（写库存流水 REFUND）→ 全部退完则订单转「已退款」(6)。"
                    + "退货退款 / 换货：只转「待买家退货」(4)，不退款不回补，等买家寄回后确认收货再处理。"
                    + "渠道失败整笔回滚，售后单可重试；商品销量不回退。")
    public R<Void> approve(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        refundService.approve(id, operator());
        return R.ok();
    }

    @PostMapping("/{id}/receive")
    @Operation(summary = "确认收货",
            description = "仅「待商家收货」(5) 可操作。退货退款：渠道退款 → 按明细回补库存 → 全部退完则订单转"
                    + "「已退款」(6)；换货：只回补退回商品库存并转「待商家补发」(6)，不退钱。"
                    + "验收不符请走拒绝，并填写理由。")
    public R<Void> receive(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        refundService.receive(id, operator());
        return R.ok();
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "拒绝售后",
            description = "待审核（审核拒绝）与待商家收货（验货不符）可拒绝，必须填写理由；"
                    + "拒绝后释放订单退款额度，整单售后会让订单回退到申请前状态。")
    public R<Void> reject(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody RefundRejectRequest request) {
        refundService.reject(id, request, operator());
        return R.ok();
    }

    @PostMapping("/batch/approve")
    @Operation(summary = "批量同意售后",
            description = "仅处理「待审核」(0) 的单，一次最多 50 单、id 去重保序。逐单独立事务、允许部分成功："
                    + "SUCCESS 已按类型推进（仅退款→已退款 1、退货退款/换货→待买家退货 4）、"
                    + "SKIPPED 处理前状态已不符（未下发任何更新）、FAILED 已尝试但业务失败（带原因）。"
                    + "金额、额度、库存、券与积分全部复用单笔实现，本接口不做任何重算。")
    public R<BatchRefundResult> batchApprove(@Valid @RequestBody BatchRefundRequest request) {
        return R.ok(batchRefundService.approve(request, operator()));
    }

    @PostMapping("/batch/reject")
    @Operation(summary = "批量拒绝售后",
            description = "仅处理「待审核」(0) 的单，理由对整批生效（2~200 字，会展示给买家）；"
                    + "逐单独立事务、允许部分成功。拒绝后逐单释放订单售后额度、整单售后会让订单回退到申请前状态。"
                    + "「待商家收货」的验货不符请走单笔拒绝。")
    public R<BatchRefundResult> batchReject(@Valid @RequestBody BatchRefundRejectRequest request) {
        return R.ok(batchRefundService.reject(request, operator()));
    }

    @PostMapping("/batch/receive")
    @Operation(summary = "批量确认收货",
            description = "仅处理「待商家收货」(5) 的单，一次最多 50 单；逐单独立事务、允许部分成功。"
                    + "退货退款→已退款(1)（退款 + 回补库存），换货→待商家补发(6)，需补差价→待买家补款(8)，"
                    + "分流由单笔服务按 diff_direction 决定。")
    public R<BatchRefundResult> batchReceive(@Valid @RequestBody BatchRefundRequest request) {
        return R.ok(batchRefundService.receive(request, operator()));
    }

    @PostMapping("/{id}/reship")
    @Operation(summary = "换货补发",
            description = "仅换货单且「待商家补发」(6) 可操作：按明细扣减换出商品库存（条件扣减防超卖，"
                    + "任一 SKU 不足整单回滚）→ 写入补发物流 → 转「换货完成」(7)。"
                    + "补发物流必填，运单号至少 4 位；不退钱、不改订单状态。")
    public R<Void> reship(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody RefundReturnRequest request) {
        refundService.reship(id, request, operator());
        return R.ok();
    }

    @PostMapping("/auto-close")
    @Operation(summary = "超时关闭待买家退货",
            description = "扫「4 待买家退货」且超过 return-timeout-days（默认 7 天，<=0 关闭该功能）未寄回的单，"
                    + "转「9 已超时关闭」。**默认 dryRun=true 只读**：不写任何数据，返回待关闭清单、"
                    + "到期日与滞期天数供预览；dryRun=false 才真正关闭，逐单独立事务、允许部分成功"
                    + "（SUCCESS 已关闭 / SKIPPED 预检时状态已不符 / FAILED 进事务后失败）。"
                    + "关闭只释放订单售后额度并把「退款中」订单退回申请前状态，"
                    + "不动库存、不退款、不退券、不返积分。")
    public R<Map<String, Object>> autoClose(
            @Parameter(description = "true 只预览不写（默认），false 真正关闭", example = "true")
            @RequestParam(defaultValue = "true") boolean dryRun) {
        return R.ok(afterSaleCloseService.autoClose(dryRun));
    }

    @GetMapping("/{id}/return-traces")
    @Operation(summary = "查看退货物流轨迹",
            description = "查询售后单寄回商品的包裹轨迹（懒同步，距上次同步超过 refresh-minutes 才拉渠道）。"
                    + "商家已收货后不再拉取；无退货单号时返回空节点与提示文案，不报错。")
    public R<Map<String, Object>> returnTraces(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        return R.ok(returnTraceService.adminTraces(id));
    }

    @PostMapping("/{id}/return-traces/sync")
    @Operation(summary = "刷新退货物流轨迹",
            description = "忽略节流窗口强制拉一次渠道；幂等落库，响应 added 为本次新增节点数。"
                    + "已收货的售后单直接返回缓存。")
    public R<Map<String, Object>> syncReturnTraces(
            @Parameter(description = "售后单 ID", example = "1") @PathVariable Long id) {
        return R.ok(returnTraceService.sync(id));
    }

    /** 审核人留痕：优先用户名，取不到时退化为 admin:userId。 */
    private String operator() {
        LoginContext.LoginUser user = LoginContext.get();
        if (user == null) {
            return "admin";
        }
        return user.username() == null || user.username().isBlank()
                ? "admin:" + user.userId() : user.username();
    }
}
