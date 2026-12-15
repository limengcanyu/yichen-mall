package com.yichen.mall.system.service;

import com.yichen.mall.framework.security.JwtProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 游客标识签名：`原始ID.签名`，密钥复用 JWT secret。
 *
 * <p>游客 userId 由 clientId 哈希得到，明文 clientId 可被任何人伪造以接管他人购物车/订单；
 * 签名后只有持有密钥的服务端能签发新标识，浏览器只负责原样回传。
 */
@Component
public class GuestIdCodec {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final char SEPARATOR = '.';

    private final byte[] secret;

    public GuestIdCodec(JwtProperties properties) {
        this.secret = properties.getSecret().getBytes(StandardCharsets.UTF_8);
    }

    /** 给原始 ID 追加签名，返回可下发给浏览器的完整标识。 */
    public String sign(String rawId) {
        return rawId + SEPARATOR + Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(rawId));
    }

    /**
     * 校验签名并取出原始 ID；缺失、格式错误或签名不匹配一律返回 null。
     */
    public String verify(String signedId) {
        if (signedId == null) {
            return null;
        }
        int index = signedId.lastIndexOf(SEPARATOR);
        if (index <= 0 || index == signedId.length() - 1) {
            return null;
        }
        String rawId = signedId.substring(0, index);
        byte[] expected = hmac(rawId);
        byte[] actual;
        try {
            actual = Base64.getUrlDecoder().decode(signedId.substring(index + 1));
        } catch (IllegalArgumentException e) {
            return null;
        }
        return MessageDigest.isEqual(expected, actual) ? rawId : null;
    }

    private byte[] hmac(String rawId) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(rawId.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 不可用", e);
        }
    }
}
