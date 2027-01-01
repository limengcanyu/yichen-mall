package com.yichen.mall.replenish.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.replenish.dto.PaymentAccountRequests;
import com.yichen.mall.replenish.dto.PaymentAccountViews;
import com.yichen.mall.replenish.service.PaymentAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端资金账户（M72，仅 ADMIN）。
 *
 * <p>账户是「钱从哪出」的主数据，付款单可选挂一个账户。<b>余额现算不落列</b>
 * （期初 − 有效付款合计），撤销付款自动回加；<b>不拦余额不足</b>——付款是已发生的财务事实，
 * 负余额只在页面标红提示。
 */
@Tag(name = "管理端资金账户", description = "付款账户主数据（建/改/启停/列表/详情）与账户资金流水")
@RestController
@RequestMapping("/api/admin/payment-accounts")
public class AdminPaymentAccountController {

    private final PaymentAccountService accountService;

    public AdminPaymentAccountController(PaymentAccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "账户列表",
            description = "每行带已付合计与现算余额（期初 − 有效付款），一次聚合不分行再查。"
                    + "KPI 是全店口径、不受关键词与状态筛选影响。keyword 同时匹配编码与名称。")
    @GetMapping
    public R<PaymentAccountViews.ListView> list(
            @Parameter(description = "区间天数：30 / 90 / 180，其它值回落 30", example = "30")
            @RequestParam(required = false) String days,
            @Parameter(description = "关键词：账户编码或名称，最多 32 字") @RequestParam(required = false)
            String keyword,
            @Parameter(description = "状态：1 启用 / 2 停用，其它值回落全部") @RequestParam(required = false)
            String status,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~50", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(accountService.list(days, keyword, status, pageNo, pageSize));
    }

    @Operation(summary = "新建账户",
            description = "编码留空自动 AC+4 位（建后不可改）；手填不得占用 AC+数字 号段。"
                    + "名称同店唯一；银行类型必须填开户行；期初余额最多两位小数（超两位直接拒绝）；"
                    + "期初日期不晚于今天。收款渠道只能取 mock / wechat / alipay，同店同渠道只能绑一个账户"
                    + "（留空 = 不接收回款）。新建账户默认启用。")
    @PostMapping
    public R<PaymentAccountViews.Row> create(@Valid @RequestBody PaymentAccountRequests.Save request) {
        return R.ok(accountService.create(request));
    }

    @Operation(summary = "编辑账户",
            description = "编码不可改（请求里的 code 一律忽略）；名称同店唯一；"
                    + "把开户行/账号/渠道/期初日期清空要显式传 null，服务层走 set() 写入。"
                    + "换渠道时校验「同店同渠道唯一」，自身不参与冲突判断。")
    @PutMapping("/{id}")
    public R<PaymentAccountViews.Row> update(
            @Parameter(description = "账户 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PaymentAccountRequests.Save request) {
        return R.ok(accountService.update(id, request));
    }

    @Operation(summary = "启停账户",
            description = "停用只是不能再选进新付款单：已挂该账户的付款、余额、流水照常统计。重复设置幂等返回当前行。")
    @PutMapping("/{id}/status")
    public R<PaymentAccountViews.Row> changeStatus(
            @Parameter(description = "账户 ID", required = true) @PathVariable Long id,
            @Valid @RequestBody PaymentAccountRequests.Status request) {
        return R.ok(accountService.changeStatus(id, request));
    }

    @Operation(summary = "账户详情",
            description = "账户行（含余额与已付）+ 最近 10 笔流水（付款时间倒序，含已撤销）。")
    @GetMapping("/{id}")
    public R<PaymentAccountViews.Detail> detail(
            @Parameter(description = "账户 ID", required = true) @PathVariable Long id) {
        return R.ok(accountService.detail(id));
    }

    @Operation(summary = "账户流水",
            description = "六来源合并（1 销售回款 / 2 采购付款 / 3 费用支出 / 4 账户调拨 / 5 预付支出 / 7 预付退回），"
                    + "含已撤销行（撤销只在状态列标注）。"
                    + "区间 [from, to+1) 左闭右开；from 缺省取账户期初日期（为空取 1970-01-01），to 缺省取今天；"
                    + "source 可选过滤，未知值当作不过滤；to 早于 from 报「结束日期不能早于开始日期」。")
    @GetMapping("/{id}/flows")
    public R<PaymentAccountViews.FlowList> flows(
            @Parameter(description = "账户 ID", required = true) @PathVariable Long id,
            @Parameter(description = "区间起（含），yyyy-MM-dd", example = "2026-01-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "区间止（含），yyyy-MM-dd", example = "2026-12-29")
            @RequestParam(required = false) String to,
            @Parameter(description = "来源：1 回款 / 2 付款 / 3 费用 / 4 转账 / 5 预付 / 7 预付退回，缺省全部",
                    example = "2")
            @RequestParam(required = false) String source,
            @Parameter(description = "页码，最小 1", example = "1") @RequestParam(defaultValue = "1") long pageNo,
            @Parameter(description = "每页条数，1~50", example = "20") @RequestParam(defaultValue = "20")
            long pageSize) {
        return R.ok(accountService.flows(id, from, to, source, pageNo, pageSize));
    }

    @Operation(summary = "资金日记账",
            description = "区间逐日的日初 / 流入 / 流出 / 日末 + 区间合计（期初、流入合计、流出合计、净变动、期末）。"
                    + "日初 = 账户期初余额 + 区间之前净流量累计；没发生额的日期补零行，区间不断档；"
                    + "区间 [from, to] 左闭右闭、最长 366 天（缺省近 30 天），from 早于期初日期时按期初日期起算。"
                    + "当 to 为今天时，期末必须等于账户当前余额（不变量 I1）。")
    @GetMapping("/{id}/journal")
    public R<PaymentAccountViews.Journal> journal(
            @Parameter(description = "账户 ID", required = true) @PathVariable Long id,
            @Parameter(description = "区间起（含），yyyy-MM-dd，缺省 29 天前", example = "2026-12-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "区间止（含），yyyy-MM-dd，缺省今天", example = "2026-12-29")
            @RequestParam(required = false) String to) {
        return R.ok(accountService.journal(id, from, to));
    }
}
