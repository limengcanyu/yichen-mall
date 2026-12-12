package com.yichen.mall.framework.security;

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

    private final SecretKey key;
    private final long expireMinutes;

    public JwtUtil(JwtProperties properties) {
        this.key = Keys.hmacShaKeyFor(properties.getSecret().getBytes(StandardCharsets.UTF_8));
        this.expireMinutes = properties.getExpireMinutes();
    }

    /** 管理端令牌：默认 ADMIN 角色。 */
    public String create(Long userId, String username) {
        return create(userId, username, "ADMIN");
    }

    /**
     * 签发令牌并写入角色声明。
     *
     * @param role ADMIN（管理端）/ MEMBER（注册会员）/ GUEST（买家游客）
     */
    public String create(Long userId, String username, String role) {
        Date now = new Date();
        Date expire = new Date(now.getTime() + expireMinutes * 60_000);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("role", role)
                .issuedAt(now)
                .expiration(expire)
                .signWith(key)
                .compact();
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
