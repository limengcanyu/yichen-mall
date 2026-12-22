package com.yichen.mall.framework.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.yichen.mall.framework.tenant.TenantContext;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;
import java.util.Set;

/**
 * MyBatis-Plus 配置：租户行级隔离 + 分页插件 + Mapper 扫描。
 *
 * <p>租户插件必须在分页插件之前注册（MP 官方要求）。
 */
@Configuration
@MapperScan("com.yichen.mall.**.mapper")
public class MybatisPlusConfig {

    private static final String TENANT_COLUMN = "tenant_id";

    /**
     * 不属于任何租户的表：租户清单本身与 Flyway 版本表。
     * 不忽略的话查 `sys_tenant` 会被追加 `tenant_id = 0` 而报未知列。
     */
    private static final Set<String> IGNORE_TABLES = Set.of("sys_tenant", "flyway_schema_history");

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(tenantLineHandler()));
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }

    /**
     * 所有业务表都带 tenant_id，统一由插件追加条件；当前租户来自 {@link TenantContext}
     * （单店部署恒为默认租户 0）。
     */
    private TenantLineHandler tenantLineHandler() {
        return new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                return new LongValue(TenantContext.getTenantId());
            }

            @Override
            public String getTenantIdColumn() {
                return TENANT_COLUMN;
            }

            @Override
            public boolean ignoreTable(String tableName) {
                return tableName != null && IGNORE_TABLES.contains(tableName.toLowerCase(Locale.ROOT));
            }
        };
    }
}
