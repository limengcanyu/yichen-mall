package com.yichen.mall.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.dashboard.dto.DashboardOverview;
import com.yichen.mall.dashboard.dto.ShopDashboardView;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.entity.Spu;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.tenant.dto.TenantView;
import com.yichen.mall.tenant.service.TenantService;
import com.yichen.mall.trade.enums.OrderStatus;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * 平台超管跨店运营看板（M41）：全平台汇总 + 各店一行，按 GMV 降序。
 *
 * <p><b>实现取舍</b>：不写 {@code GROUP BY tenant_id} 的跨店 SQL，而是逐店
 * {@code TenantContext.call(tenantId, ...)} 复用单店看板的同一套区间聚合
 * （{@link DashboardService#metricsOf}）。这样租户隔离始终由 MyBatis-Plus 租户插件保证，
 * 「每店口径与单店看板一致」是结构性保证而不是靠人肉对齐；代价是每店多几次走索引的轻量查询，
 * 店铺数量级为几十时可忽略。
 *
 * <p>口径见 {@code docs/设计_M41-店铺运营看板.md} §3：区间只认 1/7/30，汇总行的退款率与客单价
 * 按汇总值重新计算，禁止对各店比率求平均；停用店照常返回数字（判断是否需要恢复依赖这些数）。
 */
@Service
public class ShopDashboardService {

    private static final int SCALE_AMOUNT = 2;
    private static final int SCALE_RATE = 1;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int STATUS_REFUND_PENDING = 0;
    private static final int STATUS_REFUND_WAIT_RESHIP = 6;
    private static final int STATUS_REFUND_WAIT_DIFF_PAY = 8;

    static final Comparator<ShopDashboardView.ShopMetrics> RANK_ORDER =
            Comparator.comparing(ShopDashboardView.ShopMetrics::gmv).reversed()
                    .thenComparing(Comparator.comparing(ShopDashboardView.ShopMetrics::netGmv).reversed())
                    .thenComparingLong(ShopDashboardView.ShopMetrics::id);

    private final TenantService tenantService;
    private final DashboardService dashboardService;
    private final OrderMapper orderMapper;
    private final RefundMapper refundMapper;
    private final MemberMapper memberMapper;
    private final SpuMapper spuMapper;

    public ShopDashboardService(TenantService tenantService,
                                DashboardService dashboardService,
                                OrderMapper orderMapper,
                                RefundMapper refundMapper,
                                MemberMapper memberMapper,
                                SpuMapper spuMapper) {
        this.tenantService = tenantService;
        this.dashboardService = dashboardService;
        this.orderMapper = orderMapper;
        this.refundMapper = refundMapper;
        this.memberMapper = memberMapper;
        this.spuMapper = spuMapper;
    }

    /**
     * 跨店看板。
     *
     * @param days 区间天数，只接受 1/7/30，null 或其它值回落 7（与单店看板一致，不报错）
     */
    public ShopDashboardView overview(Integer days) {
        TenantService.requirePlatformAdmin("仅平台超管可查看跨店看板");
        DashboardRange range = DashboardRange.of(DashboardService.normalizeDays(days));
        List<ShopDashboardView.ShopMetrics> shops = tenantService.list(null, null).stream()
                .map(shop -> TenantContext.call(shop.getId(), () -> readShop(shop,
                        range.start(), range.end())))
                .sorted(RANK_ORDER)
                .toList();
        return new ShopDashboardView(
                new ShopDashboardView.Range(range.days(), DashboardService.label(range.days()),
                        range.startDate().toString(), range.today().toString()),
                totals(shops),
                shops);
    }

    /** 单店指标：区间部分复用单店看板聚合，全量部分（会员/商品/待办）当场查。 */
    private ShopDashboardView.ShopMetrics readShop(TenantView shop, LocalDateTime start,
                                                   LocalDateTime end) {
        DashboardOverview.Metrics metrics = dashboardService.metricsOf(start, end);
        long waitShip = dashboardService.statusCounts().getOrDefault(OrderStatus.PAID.getCode(), 0L);
        ShopDashboardView.Todos todos = new ShopDashboardView.Todos(
                waitShip,
                refundMapper.countByStatus(STATUS_REFUND_PENDING),
                refundMapper.countByStatus(STATUS_REFUND_WAIT_RESHIP),
                refundMapper.countByStatus(STATUS_REFUND_WAIT_DIFF_PAY),
                0L);
        return new ShopDashboardView.ShopMetrics(
                shop.getId(),
                shop.getCode(),
                shop.getName(),
                shop.isPlatform(),
                shop.getStatus(),
                shop.isExpired(),
                shop.getExpireAt(),
                shop.getExpireDaysLeft(),
                shop.isExpiringSoon(),
                shop.isInitialized(),
                metrics.gmv(),
                metrics.netGmv(),
                metrics.refundAmount(),
                metrics.refundRate(),
                metrics.orders(),
                metrics.paidOrders(),
                metrics.aov(),
                metrics.newMembers(),
                count(memberMapper.selectCount(null)),
                count(spuMapper.selectCount(new LambdaQueryWrapper<Spu>()
                        .eq(Spu::getStatus, 1))),
                todos);
    }

    /** 汇总行：各店求和，退款率与客单价按汇总值重算。 */
    private static ShopDashboardView.Totals totals(List<ShopDashboardView.ShopMetrics> shops) {
        BigDecimal gmv = BigDecimal.ZERO;
        BigDecimal netGmv = BigDecimal.ZERO;
        BigDecimal refundAmount = BigDecimal.ZERO;
        long orders = 0;
        long paidOrders = 0;
        long newMembers = 0;
        long memberTotal = 0;
        long onSaleSpus = 0;
        long waitShip = 0;
        long refundPending = 0;
        long waitReship = 0;
        long waitDiffPay = 0;
        long expiringShops = 0;
        for (ShopDashboardView.ShopMetrics shop : shops) {
            gmv = gmv.add(shop.gmv());
            netGmv = netGmv.add(shop.netGmv());
            refundAmount = refundAmount.add(shop.refundAmount());
            orders += shop.orders();
            paidOrders += shop.paidOrders();
            newMembers += shop.newMembers();
            memberTotal += shop.memberTotal();
            onSaleSpus += shop.onSaleSpus();
            waitShip += shop.todos().waitShip();
            refundPending += shop.todos().refundPending();
            waitReship += shop.todos().waitReship();
            waitDiffPay += shop.todos().waitDiffPay();
            if (shop.expiringSoon()) {
                expiringShops++;
            }
        }
        return new ShopDashboardView.Totals(
                money(gmv),
                money(netGmv),
                money(refundAmount),
                refundRate(gmv, refundAmount),
                orders,
                paidOrders,
                aov(gmv, paidOrders),
                newMembers,
                memberTotal,
                onSaleSpus,
                new ShopDashboardView.Todos(waitShip, refundPending, waitReship, waitDiffPay,
                        expiringShops));
    }

    /** 汇总退款率：与单店口径一致（分母 0 时 0）。 */
    static BigDecimal refundRate(BigDecimal gmv, BigDecimal refundAmount) {
        if (gmv.signum() == 0) {
            return BigDecimal.ZERO.setScale(SCALE_RATE, RoundingMode.HALF_UP);
        }
        return refundAmount.multiply(HUNDRED).divide(gmv, SCALE_RATE, RoundingMode.HALF_UP);
    }

    /** 汇总客单价：付款单 0 时 0.00。 */
    static BigDecimal aov(BigDecimal gmv, long paidOrders) {
        if (paidOrders == 0) {
            return BigDecimal.ZERO.setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
        }
        return gmv.divide(BigDecimal.valueOf(paidOrders), SCALE_AMOUNT, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(SCALE_AMOUNT, RoundingMode.HALF_UP);
    }

    private static long count(Long value) {
        return value == null ? 0L : value;
    }
}
