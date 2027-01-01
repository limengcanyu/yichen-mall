package com.yichen.mall.framework.idempotency;

import org.springframework.util.AntPathMatcher;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 幂等键相关的纯函数（M90）：头格式校验、路径归一化、哈希计算。
 *
 * <p>全部无状态、无 IO，单独一组单测覆盖。哈希算法固定 SHA-256，十六进制小写 64 位。
 */
public final class IdempotencyKeys {

    /** 客户端键：16~64 位字母、数字、下划线、中划线（UUID 天然合法，去中划线也够长）。 */
    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");

    /** 路径分隔符，用不可见字符避免拼接碰撞（如 a|b + c 与 a + b|c）。 */
    private static final char SEP = '\u0000';

    private IdempotencyKeys() {}

    /** 头格式是否合法；{@code null}/空串视为「没带」，返回 false。 */
    public static boolean validKey(String key) {
        return key != null && KEY_PATTERN.matcher(key).matches();
    }

    /** 是否「没带键」：{@code null} 或纯空白。 */
    public static boolean blank(String key) {
        return key == null || key.trim().isEmpty();
    }

    /**
     * 归一化路径：去掉查询串、把数字段替换成 {@code *}。
     *
     * <p>目的是让幂等键的作用域是「接口」而不是「资源 id」——{@code /api/coupons/12/claim} 与
     * {@code /api/coupons/13/claim} 归一后同名，资源差异交给 {@link #requestHash} 识别成键复用。
     */
    public static String normalizePath(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        String pure = path;
        int q = pure.indexOf('?');
        if (q >= 0) {
            pure = pure.substring(0, q);
        }
        String[] segments = pure.split("/", -1);
        StringBuilder sb = new StringBuilder(pure.length());
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            String seg = segments[i];
            sb.append(isNumeric(seg) ? "*" : seg);
        }
        String normalized = sb.toString();
        return normalized.isEmpty() ? "/" : normalized;
    }

    /** {@code SHA-256(tenantId | userId | 归一化路径 | 客户端键)}，即唯一键里的 {@code key_hash}。 */
    public static String keyHash(long tenantId, long userId, String normalizedPath, String key) {
        return sha256("T" + tenantId + SEP + "U" + userId + SEP + normalizedPath + SEP + key);
    }

    /** {@code SHA-256(方法 | 完整路径 | 请求体)}，用于识别「同一个键被不同请求复用」。 */
    public static String requestHash(String method, String fullPath, String body) {
        return sha256(upper(method) + SEP + (fullPath == null ? "" : fullPath) + SEP
                + (body == null ? "" : body));
    }

    /**
     * 该请求是否走幂等：开关打开 + POST + 命中白名单（Ant 风格）。
     *
     * <p>过滤器与拦截器必须用同一判据，否则会出现「包了 wrapper 却没占位」或反之。
     */
    public static boolean appliesTo(IdempotencyProperties properties, String method, String path) {
        if (properties == null || !properties.isEnabled() || method == null
                || !"POST".equalsIgnoreCase(method)) {
            return false;
        }
        if (properties.getPaths() == null || properties.getPaths().isEmpty()) {
            return false;
        }
        String pure = path == null ? "" : path;
        int q = pure.indexOf('?');
        if (q >= 0) {
            pure = pure.substring(0, q);
        }
        AntPathMatcher matcher = new AntPathMatcher();
        for (String pattern : properties.getPaths()) {
            if (pattern != null && matcher.match(pattern, pure)) {
                return true;
            }
        }
        return false;
    }

    /** 十六进制小写 SHA-256。 */
    public static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String upper(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT);
    }

    private static boolean isNumeric(String seg) {
        if (seg.isEmpty()) {
            return false;
        }
        for (int i = 0; i < seg.length(); i++) {
            if (!Character.isDigit(seg.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
