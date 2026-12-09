package com.yichen.mall.system.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.JwtUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 买家前台 · 轻量游客会话（无需注册）。
 *
 * <p>前端持久化一个 clientId（UUID），首次进入调用本接口换取 GUEST 令牌。
 * userId 由 clientId 稳定哈希到负数区间，保证：
 * 1) 同一浏览器每次得到同一 userId，购物车/订单数据稳定；
 * 2) 与自增的管理员用户 ID（正数）完全隔离；
 * 3) 不同游客互不串号。
 *
 * <p>这是 demo 级身份方案，生产环境应替换为真实的会员注册/登录体系。
 */
@RestController
@RequestMapping("/api/mall")
public class MallGuestController {

    private final JwtUtil jwtUtil;

    public MallGuestController(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @PostMapping("/guest")
    public R<Map<String, Object>> guest(@Valid @RequestBody GuestRequest request) {
        long userId = guestUserId(request.getClientId());
        String username = "guest_" + Math.abs(userId);
        String token = jwtUtil.create(userId, username, "GUEST");
        return R.ok(Map.of(
                "token", token,
                "userId", userId,
                "username", username,
                "expireMinutes", jwtUtil.getExpireMinutes()));
    }

    /** clientId → 稳定的负数 userId（Long.MIN_VALUE 特殊处理避免取绝对值溢出）。 */
    private long guestUserId(String clientId) {
        long hash = 0;
        for (byte b : clientId.getBytes(StandardCharsets.UTF_8)) {
            hash = hash * 31 + b;
        }
        long magnitude = hash == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(hash);
        return -(magnitude % 1_000_000_000_000L) - 1;
    }

    public static class GuestRequest {
        @NotBlank(message = "clientId 不能为空")
        @Size(max = 64, message = "clientId 过长")
        private String clientId;

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }
    }
}
