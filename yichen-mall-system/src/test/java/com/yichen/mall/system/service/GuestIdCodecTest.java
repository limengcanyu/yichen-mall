package com.yichen.mall.system.service;

import com.yichen.mall.framework.security.JwtProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 游客标识签名单测：往返、确定性、篡改与畸形输入。
 */
class GuestIdCodecTest {

    private static final String SECRET = "yichen-dev-secret-change-me-1234567890abcdefghij";

    private GuestIdCodec codec;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        codec = new GuestIdCodec(properties);
    }

    @Test
    void roundTripsRawId() {
        String rawId = "g-0d7f4e42-3a52-4f8c-9a58-8f0e6f8dd001";

        assertEquals(rawId, codec.verify(codec.sign(rawId)));
    }

    @Test
    void signingIsDeterministic() {
        assertEquals(codec.sign("g-1"), codec.sign("g-1"));
    }

    @Test
    void differentSecretRejectsSignature() {
        GuestIdCodec other = new GuestIdCodec(propertiesWithSecret("another-secret-1234567890abcdefghijklmn"));

        assertNull(other.verify(codec.sign("g-1")));
    }

    @Test
    void rejectsTamperedRawId() {
        String signed = codec.sign("g-1");
        String tampered = "g-2" + signed.substring(signed.indexOf('.'));

        assertNull(codec.verify(tampered));
    }

    @Test
    void rejectsTamperedSignature() {
        String signed = codec.sign("g-1");
        String tampered = signed.substring(0, signed.length() - 1) + 'x';

        assertNull(codec.verify(tampered));
    }

    @Test
    void rejectsMalformedInput() {
        assertNull(codec.verify(null));
        assertNull(codec.verify(""));
        assertNull(codec.verify("g-1"));
        assertNull(codec.verify(".only-signature"));
        assertNull(codec.verify("g-1."));
        assertNull(codec.verify("g-1.not-base64!!"));
    }

    @Test
    void rawIdMayContainDots() {
        String rawId = "g-with.dot";

        assertEquals(rawId, codec.verify(codec.sign(rawId)));
        assertNotEquals(rawId, codec.verify(codec.sign("g-with")));
    }

    private JwtProperties propertiesWithSecret(String secret) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        return properties;
    }
}
