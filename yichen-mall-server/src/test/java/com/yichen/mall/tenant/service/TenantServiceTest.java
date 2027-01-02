package com.yichen.mall.tenant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.system.entity.SysUser;
import com.yichen.mall.system.mapper.SysTenantMapper;
import com.yichen.mall.system.mapper.SysUserMapper;
import com.yichen.mall.tenant.dto.TenantCreateRequest;
import com.yichen.mall.tenant.dto.TenantRenewRequest;
import com.yichen.mall.tenant.dto.TenantUpdateRequest;
import com.yichen.mall.tenant.dto.TenantView;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 店铺管理服务：超管校验、编码归一与查重、初始化标记、停用保护、续期语义（M42）。
 */
@ExtendWith(MockitoExtension.class)
class TenantServiceTest {

    @Mock
    private SysTenantMapper tenantMapper;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private TenantDirectory tenantDirectory;

    private TenantService service;

    /** 纯单测没有 SqlSessionFactory，先用 TableInfoHelper 预热实体元数据，LambdaUpdateWrapper 才能解析列名。 */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SysTenant.class);
    }

    @BeforeEach
    void setUp() {
        service = new TenantService(tenantMapper, userMapper, jdbcTemplate, tenantDirectory, 30);
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void listRejectsTenantOwner() {
        TenantContext.setTenantId(2L);

        BizException ex = assertThrows(BizException.class, () -> service.list(null, null));

        assertEquals(403, ex.getCode());
        verifyNoInteractions(tenantMapper);
    }

    @Test
    void listRejectsTooLongKeyword() {
        BizException ex = assertThrows(BizException.class,
                () -> service.list("x".repeat(33), null));

        assertTrue(ex.getMessage().contains("关键词最多 32 字"));
    }

    @Test
    void listRejectsIllegalStatus() {
        BizException ex = assertThrows(BizException.class, () -> service.list(null, 2));

        assertTrue(ex.getMessage().contains("状态只能是 0 或 1"));
    }

    @Test
    void listMarksPlatformInitializedAndExpired() {
        SysTenant plat = tenant(0L, "plat", 1);
        SysTenant shop = tenant(2L, "shop02", 0);
        shop.setExpireAt(LocalDateTime.now().minusDays(1));
        when(tenantMapper.selectList(any())).thenReturn(List.of(plat, shop));
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of(0L));

        List<TenantView> views = service.list(null, null);

        assertTrue(views.get(0).isPlatform());
        assertTrue(views.get(0).isInitialized());
        assertFalse(views.get(0).isExpired());
        assertFalse(views.get(1).isPlatform());
        assertFalse(views.get(1).isInitialized());
        assertTrue(views.get(1).isExpired());
        // 长期店铺没有剩余天数概念；已过期店铺剩余 0 天且不再提示「即将到期」
        assertEquals(null, views.get(0).getExpireDaysLeft());
        assertFalse(views.get(0).isExpiringSoon());
        assertEquals(0, views.get(1).getExpireDaysLeft());
        assertFalse(views.get(1).isExpiringSoon());
    }

    @Test
    void listMarksExpiringSoonShopWithinThreshold() {
        SysTenant shop = tenant(2L, "shop02", 1);
        shop.setExpireAt(LocalDateTime.now().plusDays(5));
        when(tenantMapper.selectList(any())).thenReturn(List.of(shop));
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        TenantView view = service.list(null, null).get(0);

        assertEquals(5, view.getExpireDaysLeft());
        assertTrue(view.isExpiringSoon());
        assertFalse(view.isExpired());
    }

    @Test
    void listExpiringFilterNarrowsToExpireWindow() {
        when(tenantMapper.selectList(any())).thenReturn(List.of());
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        service.list(null, null, true);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SysTenant>>
                captor = ArgumentCaptor.forClass(
                        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(tenantMapper).selectList(captor.capture());
        String where = captor.getValue().getSqlSegment();
        assertTrue(where.contains("expire_at"), where);
    }

    @Test
    void listWithoutExpiringFilterDoesNotTouchExpireAt() {
        when(tenantMapper.selectList(any())).thenReturn(List.of());
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        service.list(null, null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SysTenant>>
                captor = ArgumentCaptor.forClass(
                        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(tenantMapper).selectList(captor.capture());
        assertFalse(captor.getValue().getSqlSegment().contains("expire_at"),
                captor.getValue().getSqlSegment());
    }

    @Test
    void createRejectsDuplicateCode() {
        when(tenantMapper.selectCount(any())).thenReturn(1L);

        BizException ex = assertThrows(BizException.class,
                () -> service.create(request("shop02", "二号店")));

        assertTrue(ex.getMessage().contains("店铺编码已存在"));
        verify(tenantMapper, never()).insert(any(SysTenant.class));
    }

    @Test
    void createNormalizesCodeAndReturnsSavedTenant() {
        when(tenantMapper.selectCount(any())).thenReturn(0L);
        doAnswer(invocation -> {
            SysTenant saved = invocation.getArgument(0);
            saved.setId(5L);
            return 1;
        }).when(tenantMapper).insert(any(SysTenant.class));
        when(tenantMapper.selectById(5L)).thenReturn(tenant(5L, "shop02", 1));
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of(5L));

        TenantView view = service.create(request("  SHOP02  ", " 二号店 "));

        ArgumentCaptor<SysTenant> captor = ArgumentCaptor.forClass(SysTenant.class);
        verify(tenantMapper).insert(captor.capture());
        assertEquals("shop02", captor.getValue().getCode());
        assertEquals("二号店", captor.getValue().getName());
        assertEquals(1, captor.getValue().getStatus());
        assertEquals(5L, view.getId());
        assertTrue(view.isInitialized());
    }

    @Test
    void createAlsoSeedsShopAdminAccount() {
        when(tenantMapper.selectCount(any())).thenReturn(0L);
        doAnswer(invocation -> {
            SysTenant saved = invocation.getArgument(0);
            saved.setId(6L);
            return 1;
        }).when(tenantMapper).insert(any(SysTenant.class));
        when(tenantMapper.selectById(6L)).thenReturn(tenant(6L, "shop03", 1));
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());
        doAnswer(invocation -> {
            // 账号必须落在新店铺租户里，登录才会按 (username, tenant_id) 命中
            assertEquals(6L, TenantContext.getTenantId());
            return 1;
        }).when(userMapper).insert(any(SysUser.class));

        service.create(request("shop03", "三号店"));

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(captor.capture());
        SysUser admin = captor.getValue();
        assertEquals("admin", admin.getUsername());
        assertEquals(6L, admin.getTenantId());
        assertEquals(1, admin.getStatus());
        // 新店没有任何角色与权限点，owner 必须是超管，否则没人能给自己授权（不可恢复的死锁）
        assertEquals(1, admin.getSuperAdmin());
        assertFalse("yichen123".equals(admin.getPassword()));
    }

    @Test
    void updateStatusKeepsPlatformEnabled() {
        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(0L, 0));

        assertTrue(ex.getMessage().contains("平台自营店铺不可停用"));
        verify(tenantMapper, never()).updateById(any(SysTenant.class));
    }

    @Test
    void updateStatusIsIdempotentWhenUnchanged() {
        when(tenantMapper.selectById(2L)).thenReturn(tenant(2L, "shop02", 1));

        TenantView view = service.updateStatus(2L, 1);

        assertEquals(1, view.getStatus());
        verify(tenantMapper, never()).updateById(any(SysTenant.class));
    }

    @Test
    void updateStatusTurnsShopOff() {
        when(tenantMapper.selectById(2L)).thenReturn(tenant(2L, "shop02", 1),
                tenant(2L, "shop02", 0));

        TenantView view = service.updateStatus(2L, 0);

        ArgumentCaptor<SysTenant> captor = ArgumentCaptor.forClass(SysTenant.class);
        verify(tenantMapper).updateById(captor.capture());
        assertEquals(0, captor.getValue().getStatus());
        assertEquals(0, view.getStatus());
    }

    @Test
    void updateRejectsIllegalStatus() {
        BizException ex = assertThrows(BizException.class, () -> service.updateStatus(2L, 9));

        assertTrue(ex.getMessage().contains("状态只能是 0 或 1"));
    }

    @Test
    void updateWritesEditableFieldsOnly() {
        when(tenantMapper.selectById(2L)).thenReturn(tenant(2L, "shop02", 1));
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());
        TenantUpdateRequest request = new TenantUpdateRequest();
        request.setName("新店名");
        request.setContact(" 李四 ");
        request.setPhone("13900002222");

        service.update(2L, request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysTenant>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(tenantMapper).update(isNull(), captor.capture());
        String set = captor.getValue().getSqlSet();
        assertTrue(set.contains("name="), set);
        assertTrue(set.contains("contact="), set);
        assertTrue(set.contains("phone="), set);
        // 编码是登录凭据与数据归属标识，不在可编辑字段里
        assertFalse(set.contains("code"), set);
    }

    @Test
    void updateExplicitlyWritesNullableFieldsSoTheyCanBeCleared() {
        when(tenantMapper.selectById(2L)).thenReturn(tenant(2L, "shop02", 1));
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());
        TenantUpdateRequest request = new TenantUpdateRequest();
        request.setName("长期店");

        service.update(2L, request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysTenant>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(tenantMapper).update(isNull(), captor.capture());
        String set = captor.getValue().getSqlSet();
        // 到期 / 联系人 / 电话 / 备注都以 set 形式写入，null 才会真正落库（updateById 会跳过 null）
        assertTrue(set.contains("expire_at="), set);
        assertTrue(set.contains("remark="), set);
        assertTrue(set.contains("contact="), set);
        assertTrue(set.contains("phone="), set);
    }

    @Test
    void renewExtendsFromOriginalExpireAtWhenStillValid() {
        SysTenant shop = tenant(2L, "shop02", 1);
        LocalDateTime origin = LocalDateTime.now().plusDays(10);
        shop.setExpireAt(origin);
        when(tenantMapper.selectById(2L)).thenReturn(shop);
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        service.renew(2L, renew(30, null));

        LocalDateTime target = capturedExpireAt();
        assertTrue(Math.abs(java.time.Duration.between(origin.plusDays(30), target).toMinutes()) <= 1,
                target.toString());
        verify(tenantDirectory).invalidate();
    }

    @Test
    void renewStartsFromNowWhenAlreadyExpired() {
        SysTenant shop = tenant(2L, "shop02", 1);
        shop.setExpireAt(LocalDateTime.now().minusDays(5));
        when(tenantMapper.selectById(2L)).thenReturn(shop);
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        service.renew(2L, renew(10, null));

        LocalDateTime target = capturedExpireAt();
        assertTrue(target.isAfter(LocalDateTime.now().plusDays(9)), target.toString());
        assertTrue(target.isBefore(LocalDateTime.now().plusDays(11)), target.toString());
    }

    @Test
    void renewFromPermanentShopCountsFromNow() {
        SysTenant shop = tenant(2L, "shop02", 1);
        when(tenantMapper.selectById(2L)).thenReturn(shop);
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        service.renew(2L, renew(1, null));

        assertTrue(capturedExpireAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void renewEnablesShopOnlyWhenAsked() {
        SysTenant shop = tenant(2L, "shop02", 0);
        when(tenantMapper.selectById(2L)).thenReturn(shop);
        when(jdbcTemplate.queryForList(anyString(), eq(Long.class))).thenReturn(List.of());

        service.renew(2L, renew(30, true));
        String withEnable = capturedSet();

        service.renew(2L, renew(30, null));
        String withoutEnable = capturedSet();

        assertTrue(withEnable.contains("status"), withEnable);
        assertFalse(withoutEnable.contains("status"), withoutEnable);
    }

    @Test
    void renewRejectsPlatformShop() {
        BizException ex = assertThrows(BizException.class, () -> service.renew(0L, renew(30, null)));

        assertTrue(ex.getMessage().contains("平台自营店铺长期有效"));
        verifyNoInteractions(tenantMapper);
    }

    @Test
    void renewRejectsIllegalDays() {
        for (Integer days : new Integer[] {null, 0, -1, 3651}) {
            BizException ex = assertThrows(BizException.class,
                    () -> service.renew(2L, renew(days, null)));
            assertTrue(ex.getMessage().contains("1~3650"), ex.getMessage());
        }
    }

    @Test
    void renewRejectsResultBeyondTenYears() {
        SysTenant shop = tenant(2L, "shop02", 1);
        shop.setExpireAt(LocalDateTime.now().plusDays(3600));
        when(tenantMapper.selectById(2L)).thenReturn(shop);

        BizException ex = assertThrows(BizException.class, () -> service.renew(2L, renew(100, null)));

        assertTrue(ex.getMessage().contains("3650"));
        verify(tenantMapper, never()).update(any(), any());
    }

    @Test
    void requireRejectsMissingShop() {
        BizException ex = assertThrows(BizException.class, () -> service.require(9L));

        assertEquals(404, ex.getCode());
        assertTrue(ex.getMessage().contains("店铺不存在"));
    }

    @SuppressWarnings("unchecked")
    private LocalDateTime capturedExpireAt() {
        ArgumentCaptor<LambdaUpdateWrapper<SysTenant>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(tenantMapper).update(isNull(), captor.capture());
        return captor.getValue().getParamNameValuePairs().values().stream()
                .filter(v -> v instanceof LocalDateTime)
                .map(v -> (LocalDateTime) v)
                .findFirst()
                .orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private String capturedSet() {
        ArgumentCaptor<LambdaUpdateWrapper<SysTenant>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(tenantMapper, org.mockito.Mockito.atLeastOnce()).update(isNull(), captor.capture());
        return captor.getValue().getSqlSet();
    }

    private static TenantRenewRequest renew(Integer days, Boolean enable) {
        TenantRenewRequest request = new TenantRenewRequest();
        request.setDays(days);
        request.setEnable(enable);
        return request;
    }

    private static TenantCreateRequest request(String code, String name) {
        TenantCreateRequest request = new TenantCreateRequest();
        request.setCode(code);
        request.setName(name);
        return request;
    }

    private static SysTenant tenant(Long id, String code, int status) {
        SysTenant tenant = new SysTenant();
        tenant.setId(id);
        tenant.setCode(code);
        tenant.setName(code);
        tenant.setStatus(status);
        return tenant;
    }
}
