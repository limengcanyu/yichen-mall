package com.yichen.mall.framework.tenant;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 租户目录：按店铺编码定位租户、列出启用租户。
 *
 * <p>放在 framework 是因为登录（system/member）与定时任务（trade）都要用，而这些模块之间没有
 * 依赖关系。直接走 JDBC 而不是 MyBatis，避免被租户插件追加 `tenant_id` 条件（`sys_tenant`
 * 是租户清单本身，不属于任何租户）。
 */
@Component
public class TenantDirectory {

    /** 默认店铺编码：平台自营，与 {@code sys_tenant.id = 0} 对应。 */
    public static final String PLATFORM_CODE = "plat";

    private static final String SQL_BY_CODE = "SELECT id, code, name, status FROM sys_tenant "
            + "WHERE code = ? AND deleted = 0 LIMIT 1";
    private static final String SQL_ENABLED_IDS = "SELECT id FROM sys_tenant "
            + "WHERE status = 1 AND deleted = 0 ORDER BY id";

    private final JdbcTemplate jdbcTemplate;

    public TenantDirectory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 租户精简信息，登录响应与上下文只需要这几个字段。 */
    public record TenantInfo(long id, String code, String name, int status) {
    }

    /** 店铺编码做小写归一；为空按平台自营处理。 */
    public static String normalizeCode(String code) {
        return code == null || code.isBlank() ? PLATFORM_CODE : code.trim().toLowerCase(Locale.ROOT);
    }

    public Optional<TenantInfo> findByCode(String code) {
        List<TenantInfo> rows = jdbcTemplate.query(SQL_BY_CODE,
                (rs, i) -> new TenantInfo(rs.getLong("id"), rs.getString("code"),
                        rs.getString("name"), rs.getInt("status")),
                normalizeCode(code));
        return rows.stream().findFirst();
    }

    /**
     * 取启用状态的租户；不存在或已停用统一抛「店铺不存在或已停用」，
     * 不区分两种情况，避免据此探测店铺是否存在。
     */
    public TenantInfo requireEnabled(String code) {
        TenantInfo tenant = findByCode(code)
                .orElseThrow(() -> new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用"));
        if (tenant.status() != 1) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用");
        }
        return tenant;
    }

    /**
     * 启用租户 id 列表，供定时任务逐租户执行。
     *
     * <p>表尚未就绪（如早期初始化）时回落只跑平台租户，保证任务不会因为一张表而整体失败。
     */
    public List<Long> enabledTenantIds() {
        try {
            List<Long> ids = jdbcTemplate.queryForList(SQL_ENABLED_IDS, Long.class);
            return ids.isEmpty() ? List.of(TenantContext.DEFAULT_TENANT_ID) : ids;
        } catch (RuntimeException e) {
            return List.of(TenantContext.DEFAULT_TENANT_ID);
        }
    }
}
