package com.yichen.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.common.api.ResultCode;
import com.yichen.common.exception.BizException;
import com.yichen.framework.security.JwtUtil;
import com.yichen.system.dto.LoginRequest;
import com.yichen.system.dto.LoginResponse;
import com.yichen.system.entity.SysUser;
import com.yichen.system.mapper.SysUserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 登录鉴权服务。
 */
@Service
public class AuthService {

    private static final long DEFAULT_TENANT_ID = 0L;

    private final SysUserMapper userMapper;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(SysUserMapper userMapper, JwtUtil jwtUtil) {
        this.userMapper = userMapper;
        this.jwtUtil = jwtUtil;
    }

    public LoginResponse login(LoginRequest request) {
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, request.getUsername())
                .eq(SysUser::getTenantId, DEFAULT_TENANT_ID)
                .last("LIMIT 1"));
        if (user == null
                || !passwordEncoder.matches(request.getPassword(), user.getPassword())
                || (user.getStatus() != null && user.getStatus() != 1)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "用户名或密码错误");
        }
        return new LoginResponse(jwtUtil.create(user.getId(), user.getUsername()), jwtUtil.getExpireMinutes());
    }

    public String encodePassword(String rawPassword) {
        return passwordEncoder.encode(rawPassword);
    }
}
