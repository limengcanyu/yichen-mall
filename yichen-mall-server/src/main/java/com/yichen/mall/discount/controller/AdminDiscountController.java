package com.yichen.mall.discount.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.discount.dto.DiscountViews;
import com.yichen.mall.discount.service.DiscountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端价格与让利复盘（仅 ADMIN，M68）。
 *
 * <p>四个端点全部<b>纯读</b>：不改活动、不发券、不落复盘结果。参数一律收 {@code String} 自解析——
 * {@code ?days=abc} / 未知 {@code type} 回落默认值，{@code ?limit=0} 报业务错误而不是 500
 * （同 M63 / M66 / M67 的既有约定）。
 *
 * <p>路径挂在 {@code /api/admin/discount} 下：与既有 {@code /api/admin/coupons}、
 * {@code /api/admin/promotions}、{@code /api/admin/flash-sales} 不重叠。
 */
@Tag(name = "管理端-价格与让利复盘",
        description = "四层让利（限时折扣 / 满减 / 优惠券 / 积分）的金额、占比、趋势、来源排行与叠加分布（纯读）")
@RestController
@RequestMapping("/api/admin/discount")
public class AdminDiscountController {

    private final DiscountService discountService;

    public AdminDiscountController(DiscountService discountService) {
        this.discountService = discountService;
    }

    @Operation(summary = "让利概览",
            description = "统计窗口左闭右开、按 oms_order.pay_time 归集；有效订单 = 净额（实付 − 已退）> 0，"
                    + "全退款单不计让利、部分退款按原单金额计；让利合计 = 限时折扣（明细级 "
                    + "Σ max(原价 − 成交价, 0) × 件数）+ 满减 + 券 + 积分；让利率分母为原价商品额"
                    + "（不是成交商品额）；成交商品额已含限时折扣，所以「商品额 − 满减 − 券 − 积分 + 运费 = 实付」"
                    + "里不再减折扣。baseAov / liftRate 以「无让利单」为基准，无此类单时为 null。"
                    + "days 只接受 7/30/90，其它值回落 30。")
    @GetMapping("/summary")
    public R<DiscountViews.Summary> summary(
            @Parameter(description = "统计窗口天数，只接受 7/30/90，其它值回落 30", example = "30")
            @RequestParam(required = false) String days) {
        return R.ok(discountService.summary(days));
    }

    @Operation(summary = "让利趋势",
            description = "按自然日分桶（LEFT(pay_time, 10)），点集恒为 days 个、按日期升序；"
                    + "无成交的日子金额为 0.00、单数为 0、让利率为 null（分母为 0 算不出）。"
                    + "days 只接受 7/30/90，其它值回落 30。")
    @GetMapping("/trend")
    public R<DiscountViews.Trend> trend(
            @Parameter(description = "统计窗口天数，只接受 7/30/90，其它值回落 30", example = "30")
            @RequestParam(required = false) String days) {
        return R.ok(discountService.trend(days));
    }

    @Operation(summary = "让利来源排行",
            description = "type 取 promotion / coupon / flash / point，未知或空回落 promotion；"
                    + "limit 1~20，非数字回落 10、数字越界报「排行条数只能是 1~20 条」；"
                    + "totalAmount 是该类在窗口内的让利合计（share 的分母），被 limit 截断时 Σshare < 100 属正常；"
                    + "满减名取订单快照、券名取券模板现值（订单没存券名快照）、限时折扣名取明细快照，"
                    + "积分没有活动维度固定返回单行「积分抵扣」；goodsAov 为该来源覆盖单的商品客单价，"
                    + "liftRate 相对无让利单基准，算不出时为 null。")
    @GetMapping("/sources")
    public R<DiscountViews.Sources> sources(
            @Parameter(description = "让利来源类型，未知回落 promotion", example = "promotion")
            @RequestParam(required = false) String type,
            @Parameter(description = "统计窗口天数，只接受 7/30/90，其它值回落 30", example = "30")
            @RequestParam(required = false) String days,
            @Parameter(description = "返回条数 1~20，非数字回落 10", example = "10")
            @RequestParam(required = false) String limit) {
        return R.ok(discountService.sources(type, days, limit));
    }

    @Operation(summary = "让利叠加分布",
            description = "按每单非零让利层数分 0~4 层五桶（限时折扣为明细级，存在明细折扣即算一层），"
                    + "桶顺序固定、Σ 单数恒等于概览的有效订单数；rate 为单数占比（总单数为 0 时为 null）。"
                    + "days 只接受 7/30/90，其它值回落 30。")
    @GetMapping("/stacking")
    public R<DiscountViews.Stacking> stacking(
            @Parameter(description = "统计窗口天数，只接受 7/30/90，其它值回落 30", example = "30")
            @RequestParam(required = false) String days) {
        return R.ok(discountService.stacking(days));
    }
}
