package com.yichen.mall.member.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.ClientIp;
import com.yichen.mall.member.dto.MemberLoginRequest;
import com.yichen.mall.member.dto.MemberLoginResponse;
import com.yichen.mall.member.dto.MemberRegisterRequest;
import com.yichen.mall.member.service.MemberAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 买家前台 · 会员注册与登录（无需登录即可访问）。
 */
@RestController
@RequestMapping("/api/member/auth")
public class MemberAuthController {

    private final MemberAuthService memberAuthService;

    public MemberAuthController(MemberAuthService memberAuthService) {
        this.memberAuthService = memberAuthService;
    }

    @PostMapping("/register")
    public R<MemberLoginResponse> register(@Valid @RequestBody MemberRegisterRequest request) {
        return R.ok(memberAuthService.register(request));
    }

    @PostMapping("/login")
    public R<MemberLoginResponse> login(@Valid @RequestBody MemberLoginRequest request,
                                       HttpServletRequest httpRequest) {
        return R.ok(memberAuthService.login(request, ClientIp.resolve(httpRequest)));
    }

    /** 修改密码：需会员令牌。 */
    @PutMapping("/password")
    public R<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        memberAuthService.changePassword(
                LoginContext.getUserId(), request.getOldPassword(), request.getNewPassword());
        return R.ok();
    }

    public static class ChangePasswordRequest {

        @NotBlank(message = "原密码不能为空")
        private String oldPassword;

        @NotBlank(message = "新密码不能为空")
        @Size(min = 6, max = 32, message = "新密码长度需为 6-32 位")
        private String newPassword;

        public String getOldPassword() {
            return oldPassword;
        }

        public void setOldPassword(String oldPassword) {
            this.oldPassword = oldPassword;
        }

        public String getNewPassword() {
            return newPassword;
        }

        public void setNewPassword(String newPassword) {
            this.newPassword = newPassword;
        }
    }
}
