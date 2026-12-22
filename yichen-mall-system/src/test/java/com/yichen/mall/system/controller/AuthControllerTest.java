package com.yichen.mall.system.controller;

import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.system.dto.LoginResponse;
import com.yichen.mall.system.service.AuthService;
import com.yichen.mall.system.service.CurrentUserService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端认证：登录 IP 透传、请求体校验、改密读当前管理员、当前身份来自登录上下文。
 */
class AuthControllerTest {

    private AuthService authService;
    private CurrentUserService currentUserService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        currentUserService = mock(CurrentUserService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(authService, currentUserService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void loginReturnsTokenAndPassesClientIp() throws Exception {
        when(authService.login(any(), eq("127.0.0.1")))
                .thenReturn(new LoginResponse("admin-token", 120));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"yichen123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("admin-token"))
                .andExpect(jsonPath("$.data.expireMinutes").value(120));

        verify(authService).login(any(), eq("127.0.0.1"));
    }

    @Test
    void loginRejectsBlankCredentials() throws Exception {
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(authService, never()).login(any(), any());
    }

    @Test
    void changePasswordUsesCurrentAdminId() throws Exception {
        LoginContext.set(new LoginContext.LoginUser(1L, "admin", "ADMIN"));

        mvc.perform(put("/api/auth/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"yichen123\",\"newPassword\":\"yichen456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(authService).changePassword(1L, "yichen123", "yichen456");
    }

    @Test
    void meReadsCurrentUserFromService() throws Exception {
        when(currentUserService.currentUser())
                .thenReturn(new LoginContext.LoginUser(1L, "admin", "ADMIN"));

        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.username").value("admin"));
    }
}
