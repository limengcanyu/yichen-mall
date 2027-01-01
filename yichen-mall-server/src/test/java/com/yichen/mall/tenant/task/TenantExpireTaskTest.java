package com.yichen.mall.tenant.task;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.system.mapper.SysTenantMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 到期任务：只写实状态、条件更新幂等、无到期店铺时不动缓存。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TenantExpireTaskTest {

    @Mock
    private SysTenantMapper tenantMapper;
    @Mock
    private TenantDirectory tenantDirectory;
    @Mock
    private JobRunner jobRunner;

    private TenantExpireTask task;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SysTenant.class);
    }

    @BeforeEach
    void setUp() {
        task = new TenantExpireTask(tenantMapper, tenantDirectory, jobRunner);
    }

    @Test
    @SuppressWarnings("unchecked")
    void disablesEveryExpiredShopWithConditionalUpdate() {
        when(tenantMapper.selectList(any())).thenReturn(List.of(shop(1L, "shop02"),
                shop(2L, "shop03")));
        when(tenantMapper.update(isNull(), any())).thenReturn(1, 0);

        task.runOnce();

        ArgumentCaptor<LambdaUpdateWrapper<SysTenant>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(tenantMapper, times(2)).update(isNull(), captor.capture());
        LambdaUpdateWrapper<SysTenant> wrapper = captor.getAllValues().get(0);
        // 目标状态写 0，并且以 status = 1 作为抢流转权条件（并发/重复执行只生效一次）
        assertTrue(wrapper.getSqlSet().contains("status"), wrapper.getSqlSet());
        assertTrue(wrapper.getSqlSegment().contains("status"), wrapper.getSqlSegment());
        verify(tenantDirectory).invalidate();
    }

    @Test
    @SuppressWarnings("unchecked")
    void invalidatesOnlyWhenSomethingWasActuallyDisabled() {
        when(tenantMapper.selectList(any())).thenReturn(List.of(shop(1L, "shop02")));
        when(tenantMapper.update(isNull(), any())).thenReturn(0);

        task.runOnce();

        verify(tenantDirectory, never()).invalidate();
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsCacheWorkWhenNoShopExpired() {
        when(tenantMapper.selectList(any())).thenReturn(List.of());

        task.runOnce();

        verify(tenantMapper, never()).update(isNull(), any());
        verify(tenantDirectory, never()).invalidate();
    }

    @Test
    void scheduledEntryOnlyDelegatesToRunner() {
        task.disableExpiredTenants();

        verify(jobRunner).runScheduled(task);
        verify(tenantMapper, never()).selectList(any());
    }

    private static SysTenant shop(Long id, String code) {
        SysTenant tenant = new SysTenant();
        tenant.setId(id);
        tenant.setCode(code);
        tenant.setStatus(1);
        tenant.setExpireAt(LocalDateTime.now().minusDays(1));
        return tenant;
    }
}
