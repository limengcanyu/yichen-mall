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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "管理端认证", description = "管理员登录、改密与当前身份，登录接口免鉴权")
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final CurrentUserService currentUserService;

    public AuthController(AuthService authService, CurrentUserService currentUserService) {
        this.authService = authService;
        this.currentUserService = currentUserService;
    }

    @Operation(summary = "管理员登录",
            description = "免鉴权。校验用户名密码后签发 ADMIN 角色 JWT；同一 IP 连续失败 5 次锁 15 分钟，"
                    + "登录成功清零计数；失败统一报「用户名或密码错误」不区分账号是否存在")
    @PostMapping("/login")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                 HttpServletRequest httpRequest) {
        return R.ok(authService.login(request, ClientIp.resolve(httpRequest)));
    }

    /** 修改当前管理员密码（仅 ADMIN，见 AuthInterceptor 的 /api/auth/** 角色约束）。 */
    @Operation(summary = "修改管理员密码",
            description = "需 ADMIN 令牌。校验旧密码，新密码写入 BCrypt 哈希；旧令牌不失效，需重新登录才换新令牌")
    @PutMapping("/password")
    public R<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(LoginContext.getUserId(), request.getOldPassword(), request.getNewPassword());
        return R.ok();
    }

    @Operation(summary = "当前管理员",
            description = "需 ADMIN 令牌。返回 `{userId, username}`，管理端头部展示与路由守卫用")
    @GetMapping("/me")
    public R<Map<String, Object>> me() {
        LoginContext.LoginUser user = currentUserService.currentUser();
        return R.ok(Map.of("userId", user.userId(), "username", user.username()));
    }
}
