package com.yichen.mall.system.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.ClientIp;
import com.yichen.mall.system.dto.ChangePasswordRequest;
import com.yichen.mall.system.dto.LoginRequest;
import com.yichen.mall.system.dto.LoginResponse;
import com.yichen.mall.system.service.AuthService;
import com.yichen.mall.system.service.CurrentUserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端认证接口。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final CurrentUserService currentUserService;

    public AuthController(AuthService authService, CurrentUserService currentUserService) {
        this.authService = authService;
        this.currentUserService = currentUserService;
    }

    @PostMapping("/login")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                 HttpServletRequest httpRequest) {
        return R.ok(authService.login(request, ClientIp.resolve(httpRequest)));
    }

    /** 修改当前管理员密码（仅 ADMIN，见 AuthInterceptor 的 /api/auth/** 角色约束）。 */
    @PutMapping("/password")
    public R<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(LoginContext.getUserId(), request.getOldPassword(), request.getNewPassword());
        return R.ok();
    }

    @GetMapping("/me")
    public R<Map<String, Object>> me() {
        LoginContext.LoginUser user = currentUserService.currentUser();
        return R.ok(Map.of("userId", user.userId(), "username", user.username()));
    }
}
