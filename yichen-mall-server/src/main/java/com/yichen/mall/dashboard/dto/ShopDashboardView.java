package com.yichen.mall.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 平台超管跨店运营看板（M41）响应：一个汇总行 + 每店一行。
 *
 * <p>口径见 {@code docs/设计_M41-店铺运营看板.md} §3：区间与单店看板一致（左闭右开、只认 1/7/30），
 * 每店指标直接复用单店看板的同一次聚合，汇总行的退款率与客单价用汇总值**重新计算**而不是对各店求平均。
 */
@Schema(description = "跨店运营看板：全平台汇总 + 各店一行（按 GMV 降序）")
public record ShopDashboardView(
        @Schema(description = "统计区间") Range range,
        @Schema(description = "全平台汇总") Totals total,
        @Schema(description = "各店指标，按 GMV 降序、净 GMV 降序、ID 升序") List<ShopMetrics> shops) {

    /** 统计区间：days 为 1/7/30，日期均为 yyyy-MM-dd。 */
    @Schema(description = "统计区间")
    public record Range(
            @Schema(description = "区间天数", allowableValues = {"1", "7", "30"}, example = "7") int days,
            @Schema(description = "区间显示名", example = "近 7 天") String label,
            @Schema(description = "区间起始日（含）", example = "2026-12-17") String startDate,
            @Schema(description = "区间结束日（含）", example = "2026-12-23") String endDate) {
    }

    /** 待办计数（全量累计，不随区间变化）。 */
    @Schema(description = "待办计数")
    public record Todos(
            @Schema(description = "待发货订单数", example = "3") long waitShip,
            @Schema(description = "待处理售后单数", example = "1") long refundPending,
            @Schema(description = "待商家补发的换货单数", example = "0") long waitReship,
            @Schema(description = "待买家补差价的换货单数", example = "0") long waitDiffPay,
            @Schema(description = "即将到期的店铺数（跨店看板专用，单店恒为 0）", example = "1") long expiringShops) {
    }

    /** 单个店铺的区间指标 + 经营状态。 */
    @Schema(description = "单店指标")
    public record ShopMetrics(
            @Schema(description = "店铺 ID，平台自营为 0", example = "0") long id,
            @Schema(description = "店铺编码", example = "plat") String code,
            @Schema(description = "店铺名称", example = "易宸商城（平台自营）") String name,
            @Schema(description = "是否平台自营", example = "true") boolean platform,
            @Schema(description = "状态：1 启用 0 停用", example = "1") int status,
            @Schema(description = "是否已过到期时间", example = "false") boolean expired,
            @Schema(description = "到期时间，空为长期", example = "2027-03-31 23:59:59") LocalDateTime expireAt,
            @Schema(description = "距到期剩余天数：长期为 null，已到期为 0", example = "12") Integer expireDaysLeft,
            @Schema(description = "是否即将到期（未过期且不超过提醒阈值）", example = "true") boolean expiringSoon,
            @Schema(description = "是否已初始化店铺主数据", example = "true") boolean initialized,
            @Schema(description = "区间 GMV", example = "12890.00") BigDecimal gmv,
            @Schema(description = "区间净 GMV（GMV 减退款额）", example = "12640.00") BigDecimal netGmv,
            @Schema(description = "区间退款额", example = "250.00") BigDecimal refundAmount,
            @Schema(description = "退款率百分数，1 位小数", example = "1.9") BigDecimal refundRate,
            @Schema(description = "区间下单数", example = "64") long orders,
            @Schema(description = "区间付款单数", example = "58") long paidOrders,
            @Schema(description = "客单价（GMV / 付款单）", example = "222.24") BigDecimal aov,
            @Schema(description = "区间新增会员数", example = "12") long newMembers,
            @Schema(description = "会员总数（全量）", example = "135") long memberTotal,
            @Schema(description = "在售商品数（全量）", example = "21") long onSaleSpus,
            @Schema(description = "待办计数") Todos todos) {
    }

    /** 全平台汇总：各店求和，比率重算。 */
    @Schema(description = "全平台汇总")
    public record Totals(
            @Schema(description = "区间 GMV 合计", example = "12890.00") BigDecimal gmv,
            @Schema(description = "区间净 GMV 合计", example = "12640.00") BigDecimal netGmv,
            @Schema(description = "区间退款额合计", example = "250.00") BigDecimal refundAmount,
            @Schema(description = "汇总退款率百分数（按汇总值重算）", example = "1.9") BigDecimal refundRate,
            @Schema(description = "区间下单数合计", example = "64") long orders,
            @Schema(description = "区间付款单数合计", example = "58") long paidOrders,
            @Schema(description = "汇总客单价（按汇总值重算）", example = "222.24") BigDecimal aov,
            @Schema(description = "区间新增会员合计", example = "12") long newMembers,
            @Schema(description = "会员总数合计", example = "135") long memberTotal,
            @Schema(description = "在售商品数合计", example = "21") long onSaleSpus,
            @Schema(description = "待办计数合计") Todos todos) {
    }
}
