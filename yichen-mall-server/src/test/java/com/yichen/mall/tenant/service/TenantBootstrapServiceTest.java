package com.yichen.mall.tenant.service;

import com.yichen.mall.comment.service.CommentRewardRuleService;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.product.service.CategoryService;
import com.yichen.mall.product.service.StocktakeReasonService;
import com.yichen.mall.replenish.service.PaymentAccountService;
import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.system.mapper.SysTenantMapper;
import com.yichen.mall.trade.service.FreightRuleService;
import com.yichen.mall.trade.service.MemberLevelService;
import com.yichen.mall.trade.service.PromotionService;
import com.yichen.mall.trade.service.RefundReasonService;
import com.yichen.mall.trade.service.SignInService;
import com.yichen.mall.tenant.dto.TenantBootstrapResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 新店铺初始化：十类主数据的播种条数、幂等跳过、上下文切换与权限/状态校验。
 */
@ExtendWith(MockitoExtension.class)
class TenantBootstrapServiceTest {

    private static final Long TENANT_ID = 2L;

    @Mock
    private SysTenantMapper tenantMapper;
    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private CategoryService categoryService;
    @Mock
    private FreightRuleService freightRuleService;
    @Mock
    private MemberLevelService memberLevelService;
    @Mock
    private SignInService signInService;
    @Mock
    private CommentRewardRuleService commentRewardRuleService;
    @Mock
    private RefundReasonService refundReasonService;
    @Mock
    private PromotionService promotionService;
    @Mock
    private StocktakeReasonService stocktakeReasonService;
    @Mock
    private PaymentAccountService paymentAccountService;

    private TenantBootstrapService service;

    @BeforeEach
    void setUp() {
        service = new TenantBootstrapService(tenantMapper, jdbcTemplate, categoryService,
                freightRuleService, memberLevelService, signInService, commentRewardRuleService,
                refundReasonService, promotionService, stocktakeReasonService, paymentAccountService);
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void bootstrapSeedsTenKindsInTargetTenant() {
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant(1));
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);
        // 播种必须在目标租户上下文里执行，否则主数据会落到平台自营
        doAnswer(invocation -> {
            assertEquals(TENANT_ID, TenantContext.getTenantId());
            return Map.of();
        }).when(freightRuleService).adminSave(any());

        TenantBootstrapResult result = service.bootstrap(TENANT_ID);

        assertEquals(3, result.getCreated().get(TenantBootstrapService.KEY_CATEGORIES));
        assertEquals(1, result.getCreated().get(TenantBootstrapService.KEY_FREIGHT_RULE));
        assertEquals(4, result.getCreated().get(TenantBootstrapService.KEY_LEVELS));
        assertEquals(1, result.getCreated().get(TenantBootstrapService.KEY_SIGN_IN_RULE));
        assertEquals(1, result.getCreated().get(TenantBootstrapService.KEY_COMMENT_REWARD_RULE));
        assertEquals(10, result.getCreated().get(TenantBootstrapService.KEY_REFUND_REASONS));
        assertEquals(1, result.getCreated().get(TenantBootstrapService.KEY_PROMOTION));
        assertEquals(8, result.getCreated().get(TenantBootstrapService.KEY_STOCKTAKE_REASONS));
        assertEquals(1, result.getCreated().get(TenantBootstrapService.KEY_PAYMENT_ACCOUNTS));
        // M91：新店带四个内置角色（运营 / 仓储 / 财务 / 只读审计）
        assertEquals(4, result.getCreated().get(TenantBootstrapService.KEY_ROLES));
        assertTrue(result.getSkipped().isEmpty());

        verify(categoryService, org.mockito.Mockito.times(3)).create(any());
        verify(memberLevelService, org.mockito.Mockito.times(4)).create(any());
        verify(refundReasonService, org.mockito.Mockito.times(10)).create(any());
        verify(signInService).adminSave(any());
        verify(commentRewardRuleService).adminSave(any());
        verify(promotionService).create(any());
        verify(stocktakeReasonService, org.mockito.Mockito.times(8)).create(any());
        // 新店必须有 1 个现金账户，否则第一笔付款只能记成「未指定账户」
        verify(paymentAccountService).create(any());
    }

    @Test
    void bootstrapSkipsExistingKinds() {
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant(1));
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(1);

        TenantBootstrapResult result = service.bootstrap(TENANT_ID);

        assertTrue(result.getCreated().isEmpty());
        assertEquals(10, result.getSkipped().size());
        verifyNoInteractions(categoryService, memberLevelService, refundReasonService,
                signInService, commentRewardRuleService, promotionService, stocktakeReasonService,
                paymentAccountService);
    }

    @Test
    void bootstrapRejectsDisabledTenant() {
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant(0));

        BizException ex = assertThrows(BizException.class, () -> service.bootstrap(TENANT_ID));

        assertTrue(ex.getMessage().contains("店铺已停用"));
        verify(jdbcTemplate, never()).queryForObject(anyString(), eq(Integer.class), any());
    }

    @Test
    void bootstrapRejectsMissingTenant() {
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.bootstrap(TENANT_ID));

        assertEquals(404, ex.getCode());
    }

    @Test
    void bootstrapRejectsTenantOwner() {
        TenantContext.setTenantId(TENANT_ID);

        BizException ex = assertThrows(BizException.class, () -> service.bootstrap(3L));

        assertEquals(403, ex.getCode());
        verifyNoInteractions(tenantMapper);
    }

    @Test
    void bootstrapRestoresCallerTenant() {
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant(1));
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(1);

        service.bootstrap(TENANT_ID);

        assertEquals(0L, TenantContext.getTenantId());
    }

    private static SysTenant tenant(int status) {
        SysTenant tenant = new SysTenant();
        tenant.setId(TENANT_ID);
        tenant.setCode("shop02");
        tenant.setName("二号店");
        tenant.setStatus(status);
        return tenant;
    }
}
