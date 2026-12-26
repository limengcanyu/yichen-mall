package com.yichen.mall.rfm.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.rfm.dto.MemberRfmViews;
import com.yichen.mall.rfm.service.RfmService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端会员 RFM 分层（仅 ADMIN，M67）。
 *
 * <p>三个端点全部<b>纯读</b>：不写分群结果、不改会员、不发券。参数一律收 {@code String} 自解析——
 * {@code ?days=abc} / {@code ?limit=0} / 未知 {@code segment} 不许变成 400 或 500，统一按「非法回落
 * 默认值」处理（同 M63 / M66 的既有约定）。
 *
 * <p>路径挂在 {@code /api/admin/members/rfm} 下：与既有 {@code AdminMemberController}
 * （{@code /api/admin/members}）段数不同，Spring 精确匹配优先，不重叠。
 */
@Tag(name = "管理端-会员分群", description = "会员 RFM 分层：分群汇总、群内会员清单、单会员画像（纯读）")
@RestController
@RequestMapping("/api/admin/members/rfm")
public class AdminMemberRfmController {

    private final RfmService rfmService;

    public AdminMemberRfmController(RfmService rfmService) {
        this.rfmService = rfmService;
    }

    @Operation(summary = "RFM 分群汇总",
            description = "统计窗口左闭右开、按 oms_order.pay_time 归集；有效订单 = 净额（实付 − 已退）> 0，"
                    + "全退款单不计入 F/M、部分退款按净额计；R 为自然日差（今天 0、昨天 1）；"
                    + "阈值取活跃会员的中位数（判定含等号），无活跃会员时 thresholds 三项全为 null、"
                    + "avgAmount 为 null；九群顺序固定（CHAMPION → … → HIBERNATE → LAPSED），"
                    + "Σ群人数 = memberTotal、Σ群净额 = amountTotal。days 只接受 30/90/180，其它值回落 90。")
    @GetMapping("/summary")
    public R<MemberRfmViews.Summary> summary(
            @Parameter(description = "统计窗口天数，只接受 30/90/180，其它值回落 90", example = "90")
            @RequestParam(required = false) String days) {
        return R.ok(rfmService.summary(days));
    }

    @Operation(summary = "分群会员清单",
            description = "segment 取九群编码之一，未知或空回落 CHAMPION；limit 1~50，越界或非数字回落 20；"
                    + "8 群按净额降序 → R 升序 → 会员 ID 升序，LAPSED 按注册时间降序 → 会员 ID 降序"
                    + "（新注册未买的优先触达）；返回的 memberCount 是该群总数，items 可能被 limit 截断。")
    @GetMapping("/members")
    public R<MemberRfmViews.MemberListView> members(
            @Parameter(description = "分群编码，未知回落 CHAMPION", example = "AT_RISK")
            @RequestParam(required = false) String segment,
            @Parameter(description = "统计窗口天数，只接受 30/90/180，其它值回落 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "取前 N 条，1~50，越界或非数字回落 20", example = "20")
            @RequestParam(required = false) String limit) {
        return R.ok(rfmService.members(segment, days, limit));
    }

    @Operation(summary = "单会员 RFM 画像",
            description = "R/F/M 与分群用与汇总同一个 days 窗口（days 只接受 30/90/180，回落 90），"
                    + "所以同一个人在本页与汇总里不会出现两种结论；months 只接受 3/6/12（回落 12），"
                    + "月点集恒为 months 个（空月补 0.00），按 LEFT(pay_time, 7) 分桶；"
                    + "recentOrders 返回最近 10 单并含已退款单（让运营看到退款事实）。"
                    + "本期未消费的会员返回 segment=LAPSED、rDays=null、orders=0、netAmount=0.00 而不报错；"
                    + "会员不存在或已删除时报「会员不存在」。")
    @GetMapping("/members/{id}/profile")
    public R<MemberRfmViews.Profile> profile(
            @Parameter(description = "会员 ID", example = "12") @PathVariable String id,
            @Parameter(description = "统计窗口天数，只接受 30/90/180，其它值回落 90", example = "90")
            @RequestParam(required = false) String days,
            @Parameter(description = "月点集个数，只接受 3/6/12，其它值回落 12", example = "12")
            @RequestParam(required = false) String months) {
        return R.ok(rfmService.profile(id, days, months));
    }
}
