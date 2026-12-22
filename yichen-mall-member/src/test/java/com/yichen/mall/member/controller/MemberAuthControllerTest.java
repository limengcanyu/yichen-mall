package com.yichen.mall.member.controller;

import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.member.dto.MemberInfo;
import com.yichen.mall.member.dto.MemberLoginResponse;
import com.yichen.mall.member.service.MemberAuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会员注册登录：请求体校验、登录把网关 IP 传给服务层、改密读当前登录人。
 */
class MemberAuthControllerTest {

    private MemberAuthService memberAuthService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        memberAuthService = mock(MemberAuthService.class);
        mvc = MockMvcBuilders.standaloneSetup(new MemberAuthController(memberAuthService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    private static MemberLoginResponse response() {
        MemberInfo info = new MemberInfo();
        info.setId(5L);
        info.setPhone("138****8000");
        return new MemberLoginResponse("member-token", 120, info);
    }

    @Test
    void registerIssuesToken() throws Exception {
        when(memberAuthService.register(any())).thenReturn(response());

        mvc.perform(post("/api/member/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800138000\",\"password\":\"yichen123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("member-token"))
                .andExpect(jsonPath("$.data.member.id").value(5));
    }

    @Test
    void registerRejectsBadPhoneAndShortPassword() throws Exception {
        mvc.perform(post("/api/member/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"12345\",\"password\":\"yichen123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mvc.perform(post("/api/member/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800138000\",\"password\":\"123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(memberAuthService, never()).register(any());
    }

    @Test
    void loginPassesResolvedClientIp() throws Exception {
        when(memberAuthService.login(any(), eq("10.1.2.3"))).thenReturn(response());

        mvc.perform(post("/api/member/auth/login")
                        .header("X-Forwarded-For", "10.1.2.3, 10.1.2.4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800138000\",\"password\":\"yichen123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("member-token"));

        verify(memberAuthService).login(any(), eq("10.1.2.3"));
    }

    @Test
    void changePasswordUsesCurrentMemberId() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));

        mvc.perform(put("/api/member/auth/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"old-123\",\"newPassword\":\"new-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(memberAuthService).changePassword(5L, "old-123", "new-123");
    }

    @Test
    void changePasswordRejectsBlankFields() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));

        mvc.perform(put("/api/member/auth/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"\",\"newPassword\":\"123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(memberAuthService, never()).changePassword(any(), any(), any());
    }
}
