package com.yichen.mall.framework.tenant;

import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 租户目录：编码归一、启用校验、本地缓存与失效、启用店铺列表。
 *
 * <p>缓存是买家侧每次公开请求都会走的热路径，这里锁定「同一编码在 TTL 内只查一次库」
 * 与「invalidate 后立即重查」两条契约。
 */
class TenantDirectoryTest {

    private static final TenantDirectory.TenantInfo PLAT =
            new TenantDirectory.TenantInfo(0L, "plat", "易宸商城（平台自营）", 1);
    private static final TenantDirectory.TenantInfo SHOP =
            new TenantDirectory.TenantInfo(2L, "shop03", "三号店", 1);
    private static final TenantDirectory.TenantInfo DISABLED =
            new TenantDirectory.TenantInfo(3L, "shop02", "二号店", 0);

    private JdbcTemplate jdbcTemplate;
    private TenantDirectory directory;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        directory = new TenantDirectory(jdbcTemplate);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @SuppressWarnings("unchecked")
    private void stubByCode(List<TenantDirectory.TenantInfo> rows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(rows);
    }

    @SuppressWarnings("unchecked")
    private void stubEnabled(List<TenantDirectory.TenantInfo> rows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenReturn(rows);
    }

    @Test
    void normalizeCodeLowercasesAndFallsBackToPlatform() {
        assertEquals("shop03", TenantDirectory.normalizeCode(" Shop03 "));
        assertEquals("plat", TenantDirectory.normalizeCode(null));
        assertEquals("plat", TenantDirectory.normalizeCode("   "));
    }

    @Test
    void findByCodeQueriesOnceWithinCacheWindow() {
        stubByCode(List.of(SHOP));

        Optional<TenantDirectory.TenantInfo> first = directory.findByCode("shop03");
        Optional<TenantDirectory.TenantInfo> second = directory.findByCode("SHOP03");

        assertTrue(first.isPresent());
        assertEquals(2L, second.orElseThrow().id());
        verify(jdbcTemplate, times(1)).query(anyString(), any(RowMapper.class), any(Object[].class));
    }

    @Test
    void missingCodeIsCachedToAvoidPenetration() {
        stubByCode(List.of());

        assertTrue(directory.findByCode("ghost").isEmpty());
        assertTrue(directory.findByCode("ghost").isEmpty());

        verify(jdbcTemplate, times(1)).query(anyString(), any(RowMapper.class), any(Object[].class));
    }

    @Test
    void invalidateForcesRefetch() {
        stubByCode(List.of(SHOP));
        directory.findByCode("shop03");

        directory.invalidate();
        directory.findByCode("shop03");

        verify(jdbcTemplate, times(2)).query(anyString(), any(RowMapper.class), any(Object[].class));
    }

    @Test
    void requireEnabledRejectsDisabledAndUnknown() {
        stubByCode(List.of(DISABLED));
        assertThrows(BizException.class, () -> directory.requireEnabled("shop02"));

        directory.invalidate();
        stubByCode(List.of());
        assertThrows(BizException.class, () -> directory.requireEnabled("ghost"));
    }

    @Test
    void requireEnabledReturnsEnabledShop() {
        stubByCode(List.of(PLAT));

        assertEquals(0L, directory.requireEnabled("PLAT").id());
    }

    @Test
    void enabledShopsAreCachedAndOrdered() {
        stubEnabled(List.of(PLAT, SHOP));

        List<TenantDirectory.TenantInfo> shops = directory.enabledShops();
        List<TenantDirectory.TenantInfo> again = directory.enabledShops();

        assertEquals(2, shops.size());
        assertEquals("plat", again.get(0).code());
        verify(jdbcTemplate, times(1)).query(anyString(), any(RowMapper.class));
    }

    @Test
    void enabledShopsFallBackToEmptyListWhenTableMissing() {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenThrow(new IllegalStateException("no table"));

        assertTrue(directory.enabledShops().isEmpty());
    }

    @Test
    void enabledTenantIdsFallBackToPlatform() {
        stubEnabled(List.of());

        assertEquals(List.of(TenantContext.DEFAULT_TENANT_ID), directory.enabledTenantIds());
    }

    @Test
    void enabledTenantIdsIncludeAllEnabledShops() {
        stubEnabled(List.of(PLAT, SHOP));

        assertEquals(List.of(0L, 2L), directory.enabledTenantIds());
        assertFalse(directory.enabledTenantIds().isEmpty());
    }
}
