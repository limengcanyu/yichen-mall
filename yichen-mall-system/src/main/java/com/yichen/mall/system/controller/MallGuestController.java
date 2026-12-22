package com.yichen.mall.system.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.system.service.GuestIdCodec;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * 买家前台 · 轻量游客会话（无需注册）。
 *
 * <p>浏览器的 clientId 由服务端签发（`原始ID.HMAC 签名`）：首次进入不带 clientId，
 * 服务端生成并随响应下发，前端持久化后原样回传。userId 由<b>原始 ID</b>稳定哈希到负数区间：
 * 1) 同一浏览器每次得到同一 userId，购物车/订单数据稳定；
 * 2) 与自增的管理员/会员 ID（正数）隔离；
 * 3) 签名让明文 ID 无法被伪造成他人身份。
 *
 * <p>这是 demo 级身份方案，生产环境应替换为真实的会员注册/登录体系。
 */
@Tag(name = "游客会话", description = "免注册的游客身份签发，买家未登录时的会话来源")
@RestController
@RequestMapping("/api/mall")
public class MallGuestController {

    /** 原始 ID 前缀，便于日志辨识来源。 */
    private static final String RAW_ID_PREFIX = "g-";

    private final JwtUtil jwtUtil;
    private final GuestIdCodec guestIdCodec;

    public MallGuestController(JwtUtil jwtUtil, GuestIdCodec guestIdCodec) {
        this.jwtUtil = jwtUtil;
        this.guestIdCodec = guestIdCodec;
    }

    @Operation(summary = "签发游客会话",
            description = "免鉴权。带服务端签发的 clientId 且验签通过时复用同一身份，否则新签一份"
                    + "（首次访问 / 老版明文 ID / 签名被篡改都走新签）。返回 token、clientId、userId（稳定负数）、用户名为 guest_{n}；"
                    + "游客持久化会话后可在购物车/订单/评价域复用同一套接口")
    @PostMapping("/guest")
    public R<Map<String, Object>> guest(@Valid @RequestBody(required = false) GuestRequest request) {
        String rawId = request == null ? null : guestIdCodec.verify(request.getClientId());
        if (rawId == null) {
            // 首次访问、旧版明文 ID 或签名被篡改：一律签发新身份
            rawId = RAW_ID_PREFIX + UUID.randomUUID();
        }
        long userId = guestUserId(rawId);
        String username = "guest_" + Math.abs(userId);
        String token = jwtUtil.create(userId, username, "GUEST");
        return R.ok(Map.of(
                "token", token,
                "clientId", guestIdCodec.sign(rawId),
                "userId", userId,
                "username", username,
                "expireMinutes", jwtUtil.getExpireMinutes()));
    }

    /** rawId → 稳定的负数 userId（Long.MIN_VALUE 特殊处理避免取绝对值溢出）。 */
    private long guestUserId(String rawId) {
        long hash = 0;
        for (byte b : rawId.getBytes(StandardCharsets.UTF_8)) {
            hash = hash * 31 + b;
        }
        long magnitude = hash == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(hash);
        return -(magnitude % 1_000_000_000_000L) - 1;
    }

    public static class GuestRequest {
        /** 服务端签发过的完整标识；为空表示首次访问。 */
        @Size(max = 128, message = "clientId 过长")
        private String clientId;

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }
    }
}
