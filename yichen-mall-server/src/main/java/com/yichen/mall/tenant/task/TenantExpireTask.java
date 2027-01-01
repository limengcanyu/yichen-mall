package com.yichen.mall.tenant.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.framework.job.JobCodes;
import com.yichen.mall.framework.job.JobDefinition;
import com.yichen.mall.framework.job.JobRunner;
import com.yichen.mall.framework.job.JobScope;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.system.entity.SysTenant;
import com.yichen.mall.system.mapper.SysTenantMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 店铺到期任务（M42）：把已过到期时间的启用店铺写实为停用。
 *
 * <p><b>为什么任务只写状态</b>：登录与买家选店的拦截早在 {@code TenantDirectory.active()}
 * 里按当前时钟判定，任务挂了也不会出现「过期店还能用」；这个任务只是把 {@code status} 追平事实，
 * 让管理端列表、跨店看板与日志看到的是同一份状态，不需要人再手动点停用。
 *
 * <p>条件更新 {@code status = 1 → 0} 幂等：多实例同时跑、人在任务前后手点停用，都只有一次生效。
 *
 * <p>M88 起是 {@link JobScope#GLOBAL} 任务：不区分店铺（扫的是 {@code sys_tenant} 全表），
 * 手动触发只允许平台超管（由 {@link JobRunner#runManual} 把关）。
 */
@Component
public class TenantExpireTask implements JobDefinition {

    private static final int STATUS_ENABLED = 1;
    private static final int STATUS_DISABLED = 0;

    private final SysTenantMapper tenantMapper;
    private final TenantDirectory tenantDirectory;
    private final JobRunner jobRunner;

    public TenantExpireTask(SysTenantMapper tenantMapper, TenantDirectory tenantDirectory,
                            JobRunner jobRunner) {
        this.tenantMapper = tenantMapper;
        this.tenantDirectory = tenantDirectory;
        this.jobRunner = jobRunner;
    }

    @Scheduled(fixedDelayString = "${yichen.mall.tenant.expire-check-ms:600000}")
    public void disableExpiredTenants() {
        jobRunner.runScheduled(this);
    }

    @Override
    public String code() {
        return JobCodes.TENANT_EXPIRE;
    }

    @Override
    public JobScope scope() {
        return JobScope.GLOBAL;
    }

    @Override
    public int runOnce() {
        LocalDateTime now = LocalDateTime.now();
        List<SysTenant> expired = tenantMapper.selectList(new LambdaQueryWrapper<SysTenant>()
                .select(SysTenant::getId, SysTenant::getCode, SysTenant::getExpireAt)
                .eq(SysTenant::getStatus, STATUS_ENABLED)
                .ne(SysTenant::getId, TenantContext.DEFAULT_TENANT_ID)
                .isNotNull(SysTenant::getExpireAt)
                .le(SysTenant::getExpireAt, now));
        List<String> disabled = new ArrayList<>(expired.size());
        for (SysTenant tenant : expired) {
            int rows = tenantMapper.update(null, new LambdaUpdateWrapper<SysTenant>()
                    .eq(SysTenant::getId, tenant.getId())
                    .eq(SysTenant::getStatus, STATUS_ENABLED)
                    .set(SysTenant::getStatus, STATUS_DISABLED));
            if (rows > 0) {
                disabled.add(tenant.getCode());
            }
        }
        if (!disabled.isEmpty()) {
            tenantDirectory.invalidate();
        }
        return disabled.size();
    }

    @Override
    public String detailOf(int affectedCount) {
        return "已停用到期店铺 " + affectedCount + " 家";
    }
}
