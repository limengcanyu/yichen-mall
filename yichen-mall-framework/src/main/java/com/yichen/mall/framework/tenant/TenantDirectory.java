package com.yichen.mall.framework.tenant;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 租户目录：按店铺编码定位租户、列出启用租户。
 *
 * <p>放在 framework 是因为登录（system/member）、公开接口（server）与定时任务（trade）都要用，
 * 而这些模块之间没有依赖关系。直接走 JDBC 而不是 MyBatis，避免被租户插件追加 `tenant_id`
 * 条件（`sys_tenant` 是租户清单本身，不属于任何租户）。
 *
 * <p>买家侧每个公开请求都要按 {@code X-Tenant-Code} 定位店铺，因此这里带一层本地缓存：
 * 编码 → 租户信息、启用店铺列表各缓存 {@value #CACHE_TTL_MILLIS} 毫秒（停用/新建最多延迟这么久
 * 对新请求生效）；管理端改店铺后同实例会立即 {@link #invalidate()}，不必等缓存过期。
 */
@Component
public class TenantDirectory {

    /** 默认店铺编码：平台自营，与 {@code sys_tenant.id = 0} 对应。 */
    public static final String PLATFORM_CODE = "plat";

    /** 店铺目录本地缓存时长（毫秒）。 */
    static final long CACHE_TTL_MILLIS = 60_000L;

    private static final String SQL_BY_CODE = "SELECT id, code, name, status, expire_at FROM sys_tenant "
            + "WHERE code = ? AND deleted = 0 LIMIT 1";
    private static final String SQL_ENABLED = "SELECT id, code, name, status, expire_at FROM sys_tenant "
            + "WHERE status = 1 AND deleted = 0 ORDER BY id";

    private final JdbcTemplate jdbcTemplate;

    /** 编码 → 租户；值为 {@code null} 表示查过但不存在，同样缓存住防穿透。 */
    private final Map<String, CachedTenant> codeCache = new ConcurrentHashMap<>();

    private volatile List<TenantInfo> enabledCache;
    private volatile long enabledCacheAt;

    public TenantDirectory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 租户精简信息，登录响应与上下文只需要这几个字段。
     *
     * <p>{@code expireAt} 只在内存里参与 {@link #active(LocalDateTime)} 判断：缓存 cache 的是
     * **事实**（到期时间），不是**结论**（是否还能用），否则到期最多要等缓存过期才生效。
     */
    public record TenantInfo(long id, String code, String name, int status, LocalDateTime expireAt) {

        /** 该租户此刻是否可用：启用且未过到期时间（到期时间为空视为长期）。 */
        public boolean active(LocalDateTime now) {
            return status == 1 && (expireAt == null || expireAt.isAfter(now));
        }
    }

    private record CachedTenant(TenantInfo info, long at) {
    }

    /** 店铺编码做小写归一；为空按平台自营处理。 */
    public static String normalizeCode(String code) {
        return code == null || code.isBlank() ? PLATFORM_CODE : code.trim().toLowerCase(Locale.ROOT);
    }

    public Optional<TenantInfo> findByCode(String code) {
        String normalized = normalizeCode(code);
        long now = System.currentTimeMillis();
        CachedTenant cached = codeCache.get(normalized);
        if (cached != null && now - cached.at() < CACHE_TTL_MILLIS) {
            return Optional.ofNullable(cached.info());
        }
        List<TenantInfo> rows = jdbcTemplate.query(SQL_BY_CODE, (rs, i) -> map(rs), normalized);
        TenantInfo info = rows.stream().findFirst().orElse(null);
        codeCache.put(normalized, new CachedTenant(info, now));
        return Optional.ofNullable(info);
    }

    /**
     * 取启用状态的租户；不存在或已停用统一抛「店铺不存在或已停用」，
     * 不区分两种情况，避免据此探测店铺是否存在。
     */
    public TenantInfo requireEnabled(String code) {
        TenantInfo tenant = findByCode(code)
                .orElseThrow(() -> new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用"));
        if (!tenant.active(LocalDateTime.now())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺不存在或已停用");
        }
        return tenant;
    }

    /**
     * 启用店铺列表（按 id 升序，平台自营天然在最前），供买家侧选店与定时任务取租户集合。
     *
     * <p>SQL 只按 {@code status = 1} 取「启用中」的行，到期与否在返回前用**当前时钟**过滤：
     * 这样缓存命中也立即生效，过期店铺不会因为缓存没过期而继续出现在买家选店列表里。
     *
     * <p>表尚未就绪（如早期初始化）时返回空列表，由调用方各自兜底。
     */
    public List<TenantInfo> enabledShops() {
        long now = System.currentTimeMillis();
        LocalDateTime nowTime = LocalDateTime.now();
        List<TenantInfo> cached = enabledCache;
        if (cached == null || now - enabledCacheAt >= CACHE_TTL_MILLIS) {
            try {
                cached = jdbcTemplate.query(SQL_ENABLED, (rs, i) -> map(rs));
            } catch (RuntimeException e) {
                return List.of();
            }
            enabledCache = cached;
            enabledCacheAt = now;
        }
        return cached.stream().filter(tenant -> tenant.active(nowTime)).toList();
    }

    /**
     * 启用租户 id 列表，供定时任务逐租户执行。
     *
     * <p>表尚未就绪或没有启用店铺时回落只跑平台租户，保证任务不会因为一张表而整体失败。
     */
    public List<Long> enabledTenantIds() {
        List<Long> ids = enabledShops().stream().map(TenantInfo::id).toList();
        return ids.isEmpty() ? List.of(TenantContext.DEFAULT_TENANT_ID) : ids;
    }

    private static TenantInfo map(ResultSet rs) throws SQLException {
        Timestamp expireAt = rs.getTimestamp("expire_at");
        return new TenantInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getInt("status"), expireAt == null ? null : expireAt.toLocalDateTime());
    }

    /** 清空本地缓存：管理端新建/编辑/启停/续期店铺后调用，让同实例立即生效。 */
    public void invalidate() {
        codeCache.clear();
        enabledCache = null;
        enabledCacheAt = 0L;
    }
}
