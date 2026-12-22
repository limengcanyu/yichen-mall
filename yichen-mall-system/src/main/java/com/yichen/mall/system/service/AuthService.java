package com.yichen.mall.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.framework.security.LoginAttemptLimiter;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import com.yichen.mall.system.dto.LoginRequest;
import com.yichen.mall.system.dto.LoginResponse;
import com.yichen.mall.system.entity.SysUser;
import com.yichen.mall.system.mapper.SysUserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 登录鉴权服务。
 *
 * <p>多租户：登录入参可带店铺编码，查到租户后在该租户上下文里校验账号（账号按
 * {@code (username, tenant_id)} 唯一），签发的令牌带上 {@code tid}。
 */
@Service
public class AuthService {

    private static final String LOGIN_SCOPE = "admin";
    private static final String ROLE_ADMIN = "ADMIN";

    private final SysUserMapper userMapper;
    private final JwtUtil jwtUtil;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final TenantDirectory tenantDirectory;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(SysUserMapper userMapper, JwtUtil jwtUtil,
                       LoginAttemptLimiter loginAttemptLimiter,
                       TenantDirectory tenantDirectory) {
        this.userMapper = userMapper;
        this.jwtUtil = jwtUtil;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.tenantDirectory = tenantDirectory;
    }

    public LoginResponse login(LoginRequest request, String clientIp) {
        // 未填店铺编码按平台自营；店铺不存在/停用统一报「店铺不存在或已停用」
        TenantDirectory.TenantInfo tenant = tenantDirectory.requireEnabled(request.getTenantCode());
        return TenantContext.call(tenant.id(), () -> doLogin(request, clientIp, tenant));
    }

    private LoginResponse doLogin(LoginRequest request, String clientIp,
                                  TenantDirectory.TenantInfo tenant) {
        // 限流计数在租户上下文内进行，key 带租户段，不同店铺的同名账号互不影响
        loginAttemptLimiter.checkAllowed(LOGIN_SCOPE, request.getUsername(), clientIp);
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, request.getUsername())
                .eq(SysUser::getTenantId, tenant.id())
                .last("LIMIT 1"));
        if (user == null
                || !passwordEncoder.matches(request.getPassword(), user.getPassword())
                || (user.getStatus() != null && user.getStatus() != 1)) {
            loginAttemptLimiter.onFailure(LOGIN_SCOPE, request.getUsername(), clientIp);
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "用户名或密码错误");
        }
        loginAttemptLimiter.onSuccess(LOGIN_SCOPE, request.getUsername(), clientIp);
        return new LoginResponse(
                jwtUtil.create(user.getId(), user.getUsername(), ROLE_ADMIN, tenant.id()),
                jwtUtil.getExpireMinutes(),
                new LoginResponse.Tenant(tenant.id(), tenant.code(), tenant.name()));
    }

    /**
     * 当前登录管理员修改自己的密码：校验原密码，拒绝与旧密码相同。
     */
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ResultCode.UNAUTHORIZED.getCode(), "账号不存在");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "原密码不正确");
        }
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "新密码不能与原密码相同");
        }
        SysUser update = new SysUser();
        update.setId(userId);
        update.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(update);
    }

    public String encodePassword(String rawPassword) {
        return passwordEncoder.encode(rawPassword);
    }
}
