package com.yichen.mall.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MOCK 支付渠道配置。
 *
 * <p>签名仅用于本地/测试环境模拟真实渠道验签，防止任意人伪造异步回调。
 * 生产环境不应启用 MOCK 渠道；接入真实渠道时由各渠道实现自己的平台验签。
 */
@Component
@ConfigurationProperties(prefix = "yichen.mall.payment.mock")
public class MockPaymentProperties {

    /** 是否校验回调签名，默认开启；本地调试可临时关闭 */
    private boolean verifySign = true;

    /** HMAC 密钥，生产/多实例部署必须通过环境变量覆盖 */
    private String signSecret = "yichen-dev-mock-secret";

    public boolean isVerifySign() {
        return verifySign;
    }

    public void setVerifySign(boolean verifySign) {
        this.verifySign = verifySign;
    }

    public String getSignSecret() {
        return signSecret;
    }

    public void setSignSecret(String signSecret) {
        this.signSecret = signSecret;
    }
}
