package com.yichen.mall.system.controller;

import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import com.yichen.mall.system.service.GuestIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 游客会话：合法签名复用同一身份、缺失或篡改一律新签、userId 恒为负数、clientId 长度受控。
 */
class MallGuestControllerTest {

    private GuestIdCodec guestIdCodec;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        when(jwtUtil.create(anyLong(), anyString(), eq("GUEST"))).thenReturn("guest-token");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);
        guestIdCodec = mock(GuestIdCodec.class);
        mvc = MockMvcBuilders.standaloneSetup(new MallGuestController(jwtUtil, guestIdCodec))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void firstVisitIssuesFreshIdentity() throws Exception {
        when(guestIdCodec.verify(isNull())).thenReturn(null);
        when(guestIdCodec.sign(anyString())).thenAnswer(inv -> inv.getArgument(0) + ".sig");

        mvc.perform(post("/api/mall/guest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").value("guest-token"))
                .andExpect(jsonPath("$.data.expireMinutes").value(120));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(guestIdCodec).sign(captor.capture());
        assertTrue(captor.getValue().startsWith("g-"), "原始 ID 应以 g- 前缀便于日志辨识");
    }

    @Test
    void verifiedClientIdKeepsStableNegativeUserId() throws Exception {
        when(guestIdCodec.verify("g-1.sig")).thenReturn("g-1");
        when(guestIdCodec.sign("g-1")).thenReturn("g-1.sig");

        String first = mvc.perform(post("/api/mall/guest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"g-1.sig\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.clientId").value("g-1.sig"))
                .andReturn().getResponse().getContentAsString();

        long userId = extractUserId(first);
        assertTrue(userId < 0, "游客 userId 必须落在负数区间: " + userId);
        assertEquals(-(Math.abs(hash("g-1")) % 1_000_000_000_000L) - 1, userId);
    }

    @Test
    void tamperedClientIdFallsBackToFreshIdentity() throws Exception {
        when(guestIdCodec.verify("g-1.bad")).thenReturn(null);
        when(guestIdCodec.sign(anyString())).thenReturn("new.sig");

        mvc.perform(post("/api/mall/guest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"g-1.bad\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.clientId").value("new.sig"));
    }

    @Test
    void overlongClientIdIsRejected() throws Exception {
        mvc.perform(post("/api/mall/guest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"" + "x".repeat(129) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    private static long extractUserId(String json) {
        int index = json.indexOf("\"userId\":");
        int start = index + "\"userId\":".length();
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) {
            end++;
        }
        return Long.parseLong(json.substring(start, end));
    }

    private static long hash(String rawId) {
        long hash = 0;
        for (byte b : rawId.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            hash = hash * 31 + b;
        }
        return hash;
    }
}
