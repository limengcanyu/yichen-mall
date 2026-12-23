package com.yichen.mall.framework.security;

import com.yichen.mall.framework.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发与解析工具。
 */
public class JwtUtil {

    /** 租户声明：登录/签发时写入，拦截器据此设置 {@link TenantContext}。 */
    public static final String CLAIM_TENANT = "tid";

    private final SecretKey key;
    private final long expireMinutes;

    public JwtUtil(JwtProperties properties) {
        this.key = Keys.hmacShaKeyFor(properties.getSecret().getBytes(StandardCharsets.UTF_8));
        this.expireMinutes = properties.getExpireMinutes();
    }

    /** 管理端令牌：默认 ADMIN 角色、当前租户。 */
    public String create(Long userId, String username) {
        return create(userId, username, "ADMIN", TenantContext.getTenantId());
    }

    /**
     * 签发令牌并写入角色声明，租户取当前上下文。
     *
     * @param role ADMIN（管理端）/ MEMBER（注册会员）/ GUEST（买家游客）
     */
    public String create(Long userId, String username, String role) {
        return create(userId, username, role, TenantContext.getTenantId());
    }

    /**
     * 签发令牌并显式指定租户（登录时租户还没写进上下文，用这个重载）。
     */
    public String create(Long userId, String username, String role, long tenantId) {
        Date now = new Date();
        Date expire = new Date(now.getTime() + expireMinutes * 60_000);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("role", role)
                .claim(CLAIM_TENANT, tenantId)
                .issuedAt(now)
                .expiration(expire)
                .signWith(key)
                .compact();
    }

    /**
     * 取令牌里的租户。
     *
     * <p><b>缺 tid 声明时回落平台自营（0）只是兼容无 tid 的历史令牌</b>：签发点自 M39 起一律写入 tid，
     * 令牌有效期 2 小时，正常流量里不会出现缺声明的令牌。业务代码不得依赖这个回落值来做判权，
     * 判权一律看 {@code LoginContext} 的角色 + {@code TenantContext} 的租户。
     */
    public static long tenantOf(Claims claims) {
        Object raw = claims.get(CLAIM_TENANT);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException e) {
                return TenantContext.DEFAULT_TENANT_ID;
            }
        }
        return TenantContext.DEFAULT_TENANT_ID;
    }

    /**
     * 解析并校验令牌，失败时抛出 {@link JwtException}（含过期）。
     */
    public Claims parse(String token) throws JwtException {
        try {
            return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        } catch (ExpiredJwtException e) {
            throw new JwtException("token expired", e);
        }
    }

    public long getExpireMinutes() {
        return expireMinutes;
    }
}
