package com.yichen.mall;

import com.yichen.mall.framework.security.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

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
                .andExpect(jsonPath("$.data.token").isNotEmpty());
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
        String adminToken = jwtUtil.create(1L, "admin", "ADMIN");
        mockMvc.perform(get("/api/admin/categories/tree")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
}
