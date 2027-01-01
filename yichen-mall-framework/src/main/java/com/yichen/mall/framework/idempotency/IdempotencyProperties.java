package com.yichen.mall.framework.idempotency;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 写接口幂等键配置（M90）。
 *
 * <p>白名单外置：将来上新的写接口只要在 {@code paths} 里加一行，不用改代码。
 */
@ConfigurationProperties(prefix = "yichen.mall.idempotency")
public class IdempotencyProperties {

    /** 总开关；关闭后完全回到 V65 的行为（不带幂等键的老链路）。 */
    private boolean enabled = true;

    /** 幂等记录存活小时数；过期后同键可重新占用。 */
    private long ttlHours = 24;

    /** 响应体缓存上限；超过则不缓存并标 truncated。 */
    private int maxBodyBytes = 32768;

    /** 生效的写接口（Ant 风格，仅 POST）。 */
    private List<String> paths = List.of(
            "/api/orders",
            "/api/orders/*/refunds",
            "/api/payments",
            "/api/coupons/*/claim");

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getTtlHours() {
        return ttlHours;
    }

    public void setTtlHours(long ttlHours) {
        this.ttlHours = ttlHours;
    }

    public int getMaxBodyBytes() {
        return maxBodyBytes;
    }

    public void setMaxBodyBytes(int maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    public List<String> getPaths() {
        return paths;
    }

    public void setPaths(List<String> paths) {
        this.paths = paths;
    }
}
