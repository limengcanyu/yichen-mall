package com.yichen.mall.member.controller;

import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.trade.dto.SignInRuleRequest;
import com.yichen.mall.trade.service.SignInService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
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
 * 签到三件套：会员面板与签到、公开规则提示、管理端规则读写。
 *
 * <p>三个控制器都只是交易域 {@link SignInService} 的薄壳，这里只验路由、入参与当前登录人透传。
 */
class SignInControllerTest {

    private SignInService signInService;
    private MockMvc memberMvc;
    private MockMvc mallMvc;
    private MockMvc adminMvc;

    @BeforeEach
    void setUp() {
        signInService = mock(SignInService.class);
        memberMvc = MockMvcBuilders.standaloneSetup(new MemberSignInController(signInService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        mallMvc = MockMvcBuilders.standaloneSetup(new MallSignInController(signInService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        adminMvc = MockMvcBuilders.standaloneSetup(new AdminSignInRuleController(signInService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        LoginContext.set(new LoginContext.LoginUser(5L, "13800138000", "MEMBER"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void memberViewReadsCurrentMember() throws Exception {
        when(signInService.memberView(5L)).thenReturn(Map.of("todaySigned", false, "continuousDays", 3));

        memberMvc.perform(get("/api/member/sign-in"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.continuousDays").value(3));
    }

    @Test
    void signReadsCurrentMember() throws Exception {
        when(signInService.sign(5L)).thenReturn(Map.of("rewardPoints", 5, "continuousDays", 4));

        memberMvc.perform(post("/api/member/sign-in"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rewardPoints").value(5));

        verify(signInService).sign(5L);
    }

    @Test
    void publicRuleNeedsNoLogin() throws Exception {
        LoginContext.clear();
        when(signInService.mallView()).thenReturn(Map.of("enabled", true, "text", "每天签到得 5 积分"));

        mallMvc.perform(get("/api/mall/sign-in/rule"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));
    }

    @Test
    void adminDetailDelegates() throws Exception {
        when(signInService.adminDetail()).thenReturn(Map.of("basePoints", 5, "cycleDays", 7));

        adminMvc.perform(get("/api/admin/sign-in-rule"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cycleDays").value(7));
    }

    @Test
    void adminSavePassesValidatedBody() throws Exception {
        when(signInService.adminSave(any())).thenReturn(Map.of("enabled", 1));

        adminMvc.perform(put("/api/admin/sign-in-rule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"每日签到\",\"basePoints\":5,\"cycleDays\":7,"
                                + "\"cycleBonus\":20,\"enabled\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(1));

        verify(signInService).adminSave(any(SignInRuleRequest.class));
    }

    @Test
    void adminSaveRejectsMissingFields() throws Exception {
        adminMvc.perform(put("/api/admin/sign-in-rule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"cycleDays\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(signInService, never()).adminSave(any());
    }

    @Test
    void adminSaveEnforcesCycleRange() throws Exception {
        adminMvc.perform(put("/api/admin/sign-in-rule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"每日签到\",\"basePoints\":5,\"cycleDays\":31,\"cycleBonus\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(signInService, never()).adminSave(any());
    }
}
