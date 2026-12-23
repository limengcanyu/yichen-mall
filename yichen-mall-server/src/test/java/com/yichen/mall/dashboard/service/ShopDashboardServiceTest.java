package com.yichen.mall.dashboard.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.dashboard.dto.DashboardOverview;
import com.yichen.mall.dashboard.dto.ShopDashboardView;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.member.mapper.MemberMapper;
import com.yichen.mall.product.mapper.SpuMapper;
import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.tenant.dto.TenantView;
import com.yichen.mall.tenant.service.TenantService;
import com.yichen.mall.trade.mapper.OrderMapper;
import com.yichen.mall.trade.mapper.RefundMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/**
 * 跨店看板：租户隔离（逐店 call）、GMV 排序、汇总行重算、空店与停用店、区间归一、非平台超管拒绝。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShopDashboardServiceTest {

    @Mock
    private TenantService tenantService;

    @Mock
    private DashboardService dashboardService;

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private RefundMapper refundMapper;

    @Mock
    private MemberMapper memberMapper;

    @Mock
    private SpuMapper spuMapper;

    private ShopDashboardService service;

    @BeforeEach
    void setUp() {
        service = new ShopDashboardService(tenantService, dashboardService, orderMapper,
                refundMapper, memberMapper, spuMapper);
        when(refundMapper.countByStatus(anyInt())).thenReturn(0L);
        when(memberMapper.selectCount(any())).thenReturn(0L);
        when(spuMapper.selectCount(any())).thenReturn(0L);
        when(dashboardService.statusCounts()).thenReturn(Map.of());
        // 默认：所有店区间零成交
        when(dashboardService.metricsOf(any(), any())).thenReturn(metricsOf("0"));
        TenantContext.setTenantId(TenantContext.DEFAULT_TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void rejectsNonPlatformAdmin() {
        TenantContext.setTenantId(1L);

        BizException error = assertThrows(BizException.class, () -> service.overview(7));

        assertEquals("仅平台超管可查看跨店看板", error.getMessage());
    }

    @Test
    void eachShopIsReadInItsOwnTenant() {
        when(tenantService.list(null, null)).thenReturn(List.of(shop(0L, "plat", "平台自营"),
                shop(1L, "shop02", "二号店")));
        // 指标由 TenantContext 决定：证明逐店 TenantContext.call 生效
        when(dashboardService.metricsOf(any(), any())).thenAnswer(invocation -> {
            long tid = TenantContext.getTenantId();
            return metricsOf(tid == 0L ? "100.00" : "300.00");
        });

        ShopDashboardView view = service.overview(7);

        assertEquals(2, view.shops().size());
        // GMV 降序：二号店 300 在前，平台自营 100 在后
        assertEquals("shop02", view.shops().get(0).code());
        assertEquals("plat", view.shops().get(1).code());
        assertEquals(new BigDecimal("300.00"), view.shops().get(0).gmv());
        // 汇总 = 100 + 300
        assertEquals(new BigDecimal("400.00"), view.total().gmv());
    }

    @Test
    void totalsRecomputeRateAndAovInsteadOfAveraging() {
        when(tenantService.list(null, null)).thenReturn(List.of(shop(0L, "plat", "平台自营"),
                shop(1L, "shop02", "二号店")));
        when(dashboardService.metricsOf(any(), any())).thenAnswer(invocation ->
                TenantContext.getTenantId() == 0L
                        ? metrics(1000, 100, 10, 10)   // 退款率 10.0、AOV 100.00
                        : metrics(10, 0, 1, 1));       // 退款率 0.0、AOV 10.00

        ShopDashboardView view = service.overview(7);

        // 各店退款率均值会是 5.0；汇总重算应为 100/1010 = 9.9
        assertEquals(new BigDecimal("9.9"), view.total().refundRate());
        // 汇总 AOV = 1010 / 11 = 91.82，而不是 (100.00 + 10.00)/2 = 55.00
        assertEquals(new BigDecimal("91.82"), view.total().aov());
        assertEquals(new BigDecimal("1010.00"), view.total().gmv());
        assertEquals(11, view.total().paidOrders());
    }

    @Test
    void disabledAndEmptyShopsAreListedWithZeros() {
        TenantView disabled = shop(2L, "shop03", "三号店", 0);
        when(tenantService.list(null, null)).thenReturn(List.of(shop(0L, "plat", "平台自营"),
                disabled));

        ShopDashboardView view = service.overview(7);

        assertEquals(2, view.shops().size());
        ShopDashboardView.ShopMetrics row = view.shops().stream()
                .filter(shop -> shop.id() == 2L).findFirst().orElseThrow();
        assertEquals(0, row.status());
        assertFalse(row.platform());
        assertEquals(0, row.gmv().signum());
        assertEquals(1, view.shops().stream().filter(shop -> shop.id() == 0L).count());
    }

    @Test
    void illegalDaysFallsBackToSeven() {
        when(tenantService.list(null, null)).thenReturn(List.of(shop(0L, "plat", "平台自营")));

        assertEquals(7, service.overview(99).range().days());
        assertEquals("近 7 天", service.overview(99).range().label());
        assertEquals(1, service.overview(1).range().days());
        assertEquals("今天", service.overview(1).range().label());
    }

    @Test
    void todosAndCountsAreRead() {
        when(tenantService.list(null, null)).thenReturn(List.of(shop(0L, "plat", "平台自营")));
        when(dashboardService.statusCounts()).thenReturn(Map.of(1, 3L));
        when(refundMapper.countByStatus(0)).thenReturn(1L);
        when(refundMapper.countByStatus(6)).thenReturn(2L);
        when(refundMapper.countByStatus(8)).thenReturn(4L);
        when(memberMapper.selectCount(any())).thenReturn(135L);
        when(spuMapper.selectCount(any())).thenReturn(21L);

        ShopDashboardView.ShopMetrics row = service.overview(7).shops().get(0);

        assertEquals(3, row.todos().waitShip());
        assertEquals(1, row.todos().refundPending());
        assertEquals(2, row.todos().waitReship());
        assertEquals(4, row.todos().waitDiffPay());
        assertEquals(135, row.memberTotal());
        assertEquals(21, row.onSaleSpus());
        // 汇总同步
        assertEquals(3, service.overview(7).total().todos().waitShip());
        assertTrue(row.initialized());
    }

    private static TenantView shop(long id, String code, String name) {
        return shop(id, code, name, 1, null);
    }

    private static TenantView shop(long id, String code, String name, int status) {
        return shop(id, code, name, status, null);
    }

    private static TenantView shop(long id, String code, String name, int status,
                                   LocalDateTime expireAt) {
        SysTenant tenant = new SysTenant();
        tenant.setId(id);
        tenant.setCode(code);
        tenant.setName(name);
        tenant.setStatus(status);
        tenant.setExpireAt(expireAt);
        return TenantView.of(tenant, true, LocalDateTime.now(), 30);
    }

    private static DashboardOverview.Metrics metricsOf(String gmv) {
        BigDecimal amount = new BigDecimal(gmv);
        return new DashboardOverview.Metrics(amount, amount, 0, 0, amount, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0, null);
    }

    private static DashboardOverview.Metrics metrics(long gmv, long refund, long orders, long paid) {
        BigDecimal amount = BigDecimal.valueOf(gmv).setScale(2);
        BigDecimal refundAmount = BigDecimal.valueOf(refund).setScale(2);
        return new DashboardOverview.Metrics(amount, amount.subtract(refundAmount), orders, paid,
                amount.divide(BigDecimal.valueOf(paid), 2, java.math.RoundingMode.HALF_UP),
                BigDecimal.ZERO, refundAmount,
                refund == 0 ? BigDecimal.ZERO.setScale(1) : BigDecimal.TEN, 0, 0, 0, null);
    }

    @Test
    void expiringShopsAreCountedInTotalsOnly() {
        when(tenantService.list(null, null)).thenReturn(List.of(
                shop(0L, "plat", "平台自营"),
                shop(2L, "shop03", "三号店", 1, LocalDateTime.now().plusDays(5)),
                shop(3L, "shop04", "四号店", 1, LocalDateTime.now().minusDays(1))));

        ShopDashboardView view = service.overview(7);

        ShopDashboardView.ShopMetrics expiring = row(view, 2L);
        assertTrue(expiring.expiringSoon());
        assertEquals(5, expiring.expireDaysLeft());
        assertFalse(expiring.expired());

        ShopDashboardView.ShopMetrics expired = row(view, 3L);
        assertFalse(expired.expiringSoon());
        assertEquals(0, expired.expireDaysLeft());
        assertTrue(expired.expired());

        ShopDashboardView.ShopMetrics permanent = row(view, 0L);
        assertFalse(permanent.expiringSoon());
        assertEquals(null, permanent.expireDaysLeft());
        assertEquals(null, permanent.expireAt());

        // 汇总只看「临期未过期」：已过期的四号店不重复计一次；单店待办里没有这个概念
        assertEquals(1, view.total().todos().expiringShops());
        assertEquals(0, expiring.todos().expiringShops());
    }

    private static ShopDashboardView.ShopMetrics row(ShopDashboardView view, long id) {
        return view.shops().stream().filter(shop -> shop.id() == id).findFirst().orElseThrow();
    }

    /** 防御：区间对象可用（避免未使用 import 警告不生效，同时锁定左闭右开语义）。 */
    @Test
    void rangeIsHalfOpenAndEndsToday() {
        DashboardRange range = DashboardRange.of(7);

        assertEquals(7, range.days());
        assertEquals(LocalDateTime.now().toLocalDate().plusDays(1).atStartOfDay(), range.end());
        assertEquals(range.start(), range.prevEnd());
    }
}
