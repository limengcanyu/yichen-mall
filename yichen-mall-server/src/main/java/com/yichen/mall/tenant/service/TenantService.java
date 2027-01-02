package com.yichen.mall.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yichen.mall.common.api.ResultCode;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 店铺（租户）管理服务：列表、新建、编辑、启停、续期。
 *
 * <p>只有平台自营（{@code tenant_id = 0}）的管理员能调这些方法；店铺管理员即便拿到自己的令牌
 * 也会被拒。店铺编码是登录凭据与数据归属标识，创建后不可修改。
 *
 * <p>租户表本身不在租户插件管辖范围（见 {@code MybatisPlusConfig}），因此这里的查询不会被
 * {@code tenant_id = ?} 条件过滤掉。
 */
@Service
public class TenantService {

    private static final int MAX_KEYWORD_LENGTH = 32;
    private static final int STATUS_ENABLED = 1;
    private static final int STATUS_DISABLED = 0;
    private static final String DEFAULT_ADMIN_USERNAME = "admin";
    private static final String DEFAULT_ADMIN_PASSWORD = "yichen123";
    /** 一次续期最多 3650 天（约 10 年），防止手误多打一个 0 把店续到 3026 年。 */
    private static final int MAX_RENEW_DAYS = 3650;

    /** 判断店铺是否已初始化主数据：bootstrap 一定会建运费规则，用它当探针。 */
    private static final String SQL_INITIALIZED = "SELECT DISTINCT tenant_id FROM mkt_freight_rule WHERE deleted = 0";

    private final SysTenantMapper tenantMapper;
    private final SysUserMapper userMapper;
    private final JdbcTemplate jdbcTemplate;
    private final TenantDirectory tenantDirectory;
    private final int expiringDays;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public TenantService(SysTenantMapper tenantMapper, SysUserMapper userMapper,
                         JdbcTemplate jdbcTemplate, TenantDirectory tenantDirectory,
                         @Value("${yichen.mall.tenant.expiring-days:30}") int expiringDays) {
        this.tenantMapper = tenantMapper;
        this.userMapper = userMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.tenantDirectory = tenantDirectory;
        this.expiringDays = expiringDays;
    }

    /**
     * 平台超管校验：非 0 号租户的令牌一律拒绝。租户接口与初始化都走这里，避免漏校验。
     */
    public static void requirePlatformAdmin() {
        requirePlatformAdmin("仅平台超管可管理店铺");
    }

    /** 平台超管闸门（指定文案）：判定在 {@link TenantContext#requirePlatformAdmin(String)} 一处，这里只转发。 */
    public static void requirePlatformAdmin(String message) {
        TenantContext.requirePlatformAdmin(message);
    }

    /** 兼容旧调用（跨店看板等只需要全量）：等价于不按临期筛选。 */
    public List<TenantView> list(String keyword, Integer status) {
        return list(keyword, status, null);
    }

    /**
     * 店铺列表。
     *
     * @param expiring 仅 {@code true} 时生效：只返回「未过期且剩余天数不超过提醒阈值」的店铺，
     *                 供管理端「即将到期」筛选；{@code false}/null 返回全部
     */
    public List<TenantView> list(String keyword, Integer status, Boolean expiring) {
        requirePlatformAdmin();
        LambdaQueryWrapper<SysTenant> wrapper = new LambdaQueryWrapper<>();
        String kw = trimToNull(keyword);
        if (kw != null) {
            if (kw.length() > MAX_KEYWORD_LENGTH) {
                throw new BizException(ResultCode.PARAM_ERROR.getCode(), "关键词最多 32 字");
            }
            wrapper.and(w -> w.like(SysTenant::getCode, kw).or().like(SysTenant::getName, kw));
        }
        if (status != null) {
            if (status != STATUS_ENABLED && status != STATUS_DISABLED) {
                throw new BizException(ResultCode.PARAM_ERROR.getCode(), "状态只能是 0 或 1");
            }
            wrapper.eq(SysTenant::getStatus, status);
        }
        LocalDateTime now = LocalDateTime.now();
        if (Boolean.TRUE.equals(expiring)) {
            // 到期时间为 NULL（长期）天然不满足 gt，不会误入临期列表
            wrapper.gt(SysTenant::getExpireAt, now)
                    .le(SysTenant::getExpireAt, now.plusDays(Math.max(expiringDays, 0)));
        }
        wrapper.orderByAsc(SysTenant::getId);
        Set<Long> initialized = initializedTenantIds();
        return tenantMapper.selectList(wrapper).stream()
                .map(tenant -> TenantView.of(tenant, initialized.contains(tenant.getId()), now,
                        expiringDays))
                .toList();
    }

    /**
     * 新建店铺：编码统一小写、全表唯一；状态直接启用，但主数据为空，需要再调 bootstrap。
     */
    public TenantView create(TenantCreateRequest request) {
        requirePlatformAdmin();
        String code = normalizeCode(request.getCode());
        Long exists = tenantMapper.selectCount(new LambdaQueryWrapper<SysTenant>()
                .eq(SysTenant::getCode, code));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺编码已存在");
        }
        SysTenant tenant = new SysTenant();
        tenant.setCode(code);
        tenant.setName(request.getName().trim());
        tenant.setContact(trimToNull(request.getContact()));
        tenant.setPhone(trimToNull(request.getPhone()));
        tenant.setStatus(STATUS_ENABLED);
        tenant.setExpireAt(request.getExpireAt());
        tenant.setRemark(trimToNull(request.getRemark()));
        try {
            tenantMapper.insert(tenant);
        } catch (DuplicateKeyException e) {
            // 并发新建同一编码（或历史逻辑删记录占着唯一键）由索引兜底
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "店铺编码已存在");
        }
        createAdmin(tenant.getId(), request);
        tenantDirectory.invalidate();
        return toView(require(tenant.getId()));
    }

    /**
     * 编辑店铺资料：只改名称/联系方式/到期时间/备注，编码与状态各有专用入口。
     *
     * <p>用 {@link LambdaUpdateWrapper} 显式 set 这几个字段，而不是 {@code updateById}：
     * 后者会跳过 null 字段，导致「清空到期时间（回到长期）/ 清空联系人」永远写不进去。
     */
    public TenantView update(Long id, TenantUpdateRequest request) {
        requirePlatformAdmin();
        require(id);
        tenantMapper.update(null, new LambdaUpdateWrapper<SysTenant>()
                .eq(SysTenant::getId, id)
                .set(SysTenant::getName, request.getName().trim())
                .set(SysTenant::getContact, trimToNull(request.getContact()))
                .set(SysTenant::getPhone, trimToNull(request.getPhone()))
                .set(SysTenant::getExpireAt, request.getExpireAt())
                .set(SysTenant::getRemark, trimToNull(request.getRemark())));
        tenantDirectory.invalidate();
        return toView(require(id));
    }

    /**
     * 启停店铺：停用后该店登录与买家侧选店都报「店铺不存在或已停用」。
     *
     * <p>停用不撤已签发令牌（按 JWT 有效期自然过期，见 M39 口径），但会让店铺目录缓存立即失效，
     * 后续请求不再按该店编码定位到数据。
     *
     * @param status 1 启用 / 0 停用
     */
    @AuditAction(module = OperModules.SHOP, action = "tenant.status", name = "店铺启停",
            targetType = "tenant")
    public TenantView updateStatus(Long id, Integer status) {
        requirePlatformAdmin();
        if (status == null || (status != STATUS_ENABLED && status != STATUS_DISABLED)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "状态只能是 0 或 1");
        }
        if (id != null && id == TenantContext.DEFAULT_TENANT_ID && status == STATUS_DISABLED) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "平台自营店铺不可停用");
        }
        SysTenant tenant = require(id);
        if (tenant.getStatus() != null && tenant.getStatus() == status) {
            return toView(tenant);
        }
        SysTenant update = new SysTenant();
        update.setId(id);
        update.setStatus(status);
        tenantMapper.updateById(update);
        tenantDirectory.invalidate();
        AuditContext.summary("把店铺「" + tenant.getCode() + "」"
                + (status == STATUS_ENABLED ? "启用" : "停用"));
        AuditContext.target(id, tenant.getCode());
        AuditContext.detail("name", tenant.getName());
        AuditContext.detail("statusBefore", tenant.getStatus() == null ? null : tenant.getStatus());
        AuditContext.detail("statusAfter", status);
        return toView(require(id));
    }

    /**
     * 续期：在「当前到期时间」与「现在」两者较晚者上顺延，避免提前续期把剩余时间抹掉。
     *
     * <p>续期不自动启用店铺（{@code enable=true} 才顺手启用）：到期被任务停用的店，
     * 续期后是否恢复经营是由人决定的动作，不该由「多买了 30 天」隐式决定。
     *
     * @param request days 1~3650；enable 为 true 时同时把状态置为启用
     */
    public TenantView renew(Long id, TenantRenewRequest request) {
        requirePlatformAdmin();
        if (id != null && id == TenantContext.DEFAULT_TENANT_ID) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "平台自营店铺长期有效，无需续期");
        }
        Integer days = request.getDays();
        if (days == null || days < 1 || days > MAX_RENEW_DAYS) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "续期天数需在 1~3650 天之间");
        }
        SysTenant tenant = require(id);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime base = tenant.getExpireAt() == null || tenant.getExpireAt().isBefore(now)
                ? now : tenant.getExpireAt();
        LocalDateTime target = base.plusDays(days);
        if (target.isAfter(now.plusDays(MAX_RENEW_DAYS))) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "续期后到期时间不能超过 " + MAX_RENEW_DAYS + " 天");
        }
        LambdaUpdateWrapper<SysTenant> wrapper = new LambdaUpdateWrapper<SysTenant>()
                .eq(SysTenant::getId, id)
                .set(SysTenant::getExpireAt, target);
        if (Boolean.TRUE.equals(request.getEnable())) {
            wrapper.set(SysTenant::getStatus, STATUS_ENABLED);
        }
        tenantMapper.update(null, wrapper);
        tenantDirectory.invalidate();
        return toView(require(id));
    }

    /**
     * 为新店建管理员账号：没有账号的店铺登录不了，等于不可用。
     *
     * <p>{@code sys_user} 的唯一键是 {@code (username, tenant_id)}，所以各店可以都叫 {@code admin}；
     * 密码走 BCrypt，与平台自营账号同一套校验。
     *
     * <p><b>必须置 {@code super_admin = 1}</b>（M91）：新店没有任何角色与权限点，owner 若不是超管
     * 就进不了角色权限页，也没有人能给自己授权——那是不可恢复的死锁。收窄权限由 owner 建角色、
     * 给其他管理员分配，而不是让第一任管理员从零权限起步。
     */
    private void createAdmin(Long tenantId, TenantCreateRequest request) {
        SysUser user = new SysUser();
        user.setUsername(trimToNull(request.getAdminUsername()) == null
                ? DEFAULT_ADMIN_USERNAME : request.getAdminUsername().trim());
        user.setPassword(passwordEncoder.encode(trimToNull(request.getAdminPassword()) == null
                ? DEFAULT_ADMIN_PASSWORD : request.getAdminPassword()));
        user.setNickname("店铺管理员");
        user.setStatus(STATUS_ENABLED);
        user.setSuperAdmin(1);
        user.setTenantId(tenantId);
        TenantContext.call(tenantId, () -> userMapper.insert(user));
    }

    /** 按 id 取店铺，不存在报「店铺不存在」。 */
    public SysTenant require(Long id) {
        if (id == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "店铺不存在");
        }
        SysTenant tenant = tenantMapper.selectById(id);
        if (tenant == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "店铺不存在");
        }
        return tenant;
    }

    /** 编码归一：去空白转小写；空值不允许（调用方已过 Bean Validation，这里兜底）。 */
    public static String normalizeCode(String code) {
        String value = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请填写店铺编码");
        }
        return value;
    }

    private TenantView toView(SysTenant tenant) {
        boolean initialized = initializedTenantIds().contains(tenant.getId());
        return TenantView.of(tenant, initialized, LocalDateTime.now(), expiringDays);
    }

    private Set<Long> initializedTenantIds() {
        return new HashSet<>(jdbcTemplate.queryForList(SQL_INITIALIZED, Long.class));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
