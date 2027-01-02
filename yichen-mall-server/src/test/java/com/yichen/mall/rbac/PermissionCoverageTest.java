package com.yichen.mall.rbac;

import com.yichen.mall.framework.rbac.PermCodes;
import com.yichen.mall.framework.rbac.PermissionRules;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 权限点静态全覆盖（M91）：扫全部模块源码里以 /api/admin 开头的类级路径映射，
 * 断言每一条都能落到确定的权限点（或落在白名单里）。
 *
 * <p><b>为什么是扫源码而不是反射</b>：管理端控制器分散在 7 个模块，framework 模块的单测看不到
 * 别的模块的 class；只有读源码能在这里做到「全仓一次看完」。这也是本套的守门意义——
 * 新加一个 {@code /api/admin/xxx} 而忘了在 {@code PermissionRules} 登记，这里必红。
 *
 * <p>类级只写到 {@code /api/admin} 的控制器（目前只有 RBAC 自己一个）要再往下看方法级
 * {@code @GetMapping("/roles")}，否则 {@code roles} 段会被漏掉。
 */
class PermissionCoverageTest {

    /** 类级路径映射；只关心 /api/admin 开头的前缀。 */
    private static final Pattern CLASS_MAPPING =
            Pattern.compile("@RequestMapping\\(\"(/api/admin[^\"]*)\"\\)");

    /** 方法级路径映射（GET/POST/PUT/DELETE/PATCH）。 */
    private static final Pattern METHOD_MAPPING =
            Pattern.compile("@(Get|Post|Put|Delete|Patch)Mapping\\(\"([^\"]+)\"\\)");

    private static final String ADMIN_BASE = "/api/admin";

    /** 一个待校验的管理端端点：HTTP 方法 + 完整路径。 */
    private record Endpoint(String method, String path) {
    }

    @Test
    void everyAdminEndpointResolvesToAPerm() throws IOException {
        List<Endpoint> endpoints = scanEndpoints();
        assertTrue(endpoints.size() >= 100, "扫到的 /api/admin 端点数过少，正则可能失效：" + endpoints.size());

        List<String> unregistered = new ArrayList<>();
        List<String> whitelisted = new ArrayList<>();
        for (Endpoint endpoint : endpoints) {
            String firstSegment = firstSegment(endpoint.path());
            if (PermissionRules.whitelist().contains(firstSegment)) {
                whitelisted.add(endpoint.method() + " " + endpoint.path());
                continue;
            }
            String perm = PermissionRules.of(endpoint.method(), endpoint.path());
            if (perm == null) {
                unregistered.add(endpoint.method() + " " + endpoint.path() + "（未归点）");
                continue;
            }
            // 兜底值说明这段没登记：只有 roles / users 本身合法地落在 rbac:manage
            if (PermCodes.RBAC_MANAGE.code().equals(perm)
                    && !"roles".equals(firstSegment) && !"users".equals(firstSegment)) {
                unregistered.add(endpoint.method() + " " + endpoint.path() + "（走了兜底 rbac:manage）");
            }
        }
        assertEquals(List.of(), unregistered,
                "以下 /api/admin 端点没有在 PermissionRules 登记权限点：" + unregistered);
        assertFalse(whitelisted.isEmpty(), "白名单资源段一个都没扫到，说明规则表与控制器脱节");
    }

    @Test
    void everyRegisteredSegmentExistsInCode() throws IOException {
        Set<String> seen = new LinkedHashSet<>();
        for (Endpoint endpoint : scanEndpoints()) {
            String segment = firstSegment(endpoint.path());
            if (!segment.isEmpty()) {
                seen.add(segment);
            }
        }
        List<String> stale = new ArrayList<>();
        for (String segment : PermissionRules.knownSegments()) {
            if (!seen.contains(segment)) {
                stale.add(segment);
            }
        }
        assertEquals(List.of(), stale, "规则表登记了代码里不存在的资源段：" + stale);
        for (String segment : PermissionRules.whitelist()) {
            assertTrue(seen.contains(segment), "白名单资源段在代码里不存在：" + segment);
        }
        assertNotNull(PermCodes.codes());
    }

    private static String firstSegment(String path) {
        String rest = path.startsWith(ADMIN_BASE + "/") ? path.substring(ADMIN_BASE.length() + 1) : "";
        return rest.isEmpty() ? "" : rest.split("/")[0];
    }

    /** 扫全部模块的 {@code src/main/java}，抽出管理端端点（类级前缀 + 需要时的方法级路径）。 */
    private static List<Endpoint> scanEndpoints() throws IOException {
        Path root = repositoryRoot();
        List<Endpoint> endpoints = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> modules = Files.list(root)) {
            for (Path module : modules.toList()) {
                Path sourceDir = module.resolve("src/main/java");
                if (!Files.isDirectory(sourceDir)) {
                    continue;
                }
                try (Stream<Path> walk = Files.walk(sourceDir)) {
                    for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                        scanned++;
                        String content = Files.readString(file, StandardCharsets.UTF_8);
                        if (!content.contains("/api/admin")) {
                            continue;
                        }
                        Matcher classMatcher = CLASS_MAPPING.matcher(content);
                        while (classMatcher.find()) {
                            String prefix = classMatcher.group(1);
                            if (ADMIN_BASE.equals(prefix)) {
                                endpoints.addAll(methodLevelEndpoints(prefix, content));
                            } else {
                                // 类级已带资源段：读、写各校验一次即可（子路径不改变权限点归属）
                                endpoints.add(new Endpoint("GET", prefix));
                                endpoints.add(new Endpoint("POST", prefix));
                            }
                        }
                    }
                }
            }
        }
        assertTrue(scanned > 200, "扫描的源码文件数异常，可能没覆盖到模块：" + scanned);
        return endpoints;
    }

    private static List<Endpoint> methodLevelEndpoints(String prefix, String content) {
        List<Endpoint> endpoints = new ArrayList<>();
        Matcher matcher = METHOD_MAPPING.matcher(content);
        while (matcher.find()) {
            String method = matcher.group(1).toUpperCase().replace("PATCH", "PUT");
            String path = matcher.group(2);
            endpoints.add(new Endpoint(method, prefix + (path.startsWith("/") ? path : "/" + path)));
        }
        return endpoints;
    }

    /**
     * 仓库根：surefire 的 basedir 是 {@code yichen-mall-server}，上跳一级即是。
     * 用根 pom 里含 yichen-mall 特征确认没走错目录。
     */
    private static Path repositoryRoot() throws IOException {
        Path candidate = Paths.get("..").toAbsolutePath().normalize();
        Path pom = candidate.resolve("pom.xml");
        assertTrue(Files.isRegularFile(pom), "找不到仓库根 pom.xml：" + pom);
        assertTrue(Files.readString(pom, StandardCharsets.UTF_8).contains("yichen-mall"),
                "上跳一级不是本仓根目录：" + candidate);
        return candidate;
    }
}
