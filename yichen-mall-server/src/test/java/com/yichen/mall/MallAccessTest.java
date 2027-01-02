package com.yichen.mall;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.system.entity.SysUser;
import com.yichen.mall.system.mapper.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 买家前台访问控制测试：公开浏览免登录、游客令牌不能访问管理端接口。
 */
@SpringBootTest
@AutoConfigureMockMvc
class MallAccessTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Test
    void categoryTreeIsPublic() throws Exception {
        mockMvc.perform(get("/api/mall/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void spuListIsPublic() throws Exception {
        mockMvc.perform(get("/api/mall/spus"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void guestSessionIssuesToken() throws Exception {
        mockMvc.perform(post("/api/mall/guest")
                        .contentType("application/json")
                        .content("{\"clientId\":\"test-client-001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.clientId").isNotEmpty());
    }

    @Test
    void guestClientIdIsSignedAndStable() throws Exception {
        JsonNode first = guest(null);
        String clientId = first.path("clientId").asText();
        long userId = first.path("userId").asLong();
        assertTrue(clientId.contains("."), "clientId 应带签名段");

        JsonNode second = guest(clientId);
        assertEquals(userId, second.path("userId").asLong());
        assertEquals(clientId, second.path("clientId").asText());
    }

    @Test
    void tamperedGuestClientIdGetsNewIdentity() throws Exception {
        JsonNode first = guest(null);
        String clientId = first.path("clientId").asText();
        String tampered = "g-" + UUID.randomUUID() + clientId.substring(clientId.indexOf('.'));

        JsonNode second = guest(tampered);
        assertNotEquals(first.path("userId").asLong(), second.path("userId").asLong());
        assertNotEquals(clientId, second.path("clientId").asText());
    }

    /** 不带 clientId 表示首次访问，服务端签发新身份。 */
    private JsonNode guest(String clientId) throws Exception {
        String body = clientId == null
                ? "{}"
                : objectMapper.writeValueAsString(Map.of("clientId", clientId));
        String response = mockMvc.perform(post("/api/mall/guest")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readTree(response).path("data");
    }

    @Test
    void guestTokenCannotAccessAdminApi() throws Exception {
        String guestToken = jwtUtil.create(-12345L, "guest_12345", "GUEST");
        mockMvc.perform(get("/api/admin/categories/tree")
                        .header("Authorization", "Bearer " + guestToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void adminTokenCanAccessAdminApi() throws Exception {
        // 不硬编码 userId：初始管理员的 id 取决于建号时机（干净库是 1，本地重建过的库可能更大），
        // 且 M91 之后管理端还要过权限点校验——初始管理员必须是超管，否则管理端全线 403
        SysUser admin = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, "admin"));
        assertNotNull(admin, "启动时应由 AdminInitializer 建好初始管理员");
        assertEquals(1, admin.getSuperAdmin(), "初始管理员必须是超管，否则管理端接口全部 403");
        String adminToken = jwtUtil.create(admin.getId(), "admin", "ADMIN");
        mockMvc.perform(get("/api/admin/categories/tree")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
}
