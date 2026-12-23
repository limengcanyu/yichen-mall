package com.yichen.mall.tenant;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 店铺数据隔离契约的静态门禁（M43）。
 *
 * <p>契约写在 {@code docs/设计_M43-店铺数据隔离审计.md}，这里把其中 4 条做成可失败的规则：
 * 违反契约的代码会让 {@code mvn verify} 直接报错，而不是靠 code review 记忆。
 *
 * <p><b>加白名单必须改本文件</b>——这是设计意图：绕过隔离契约要留下一次显式修改，
 * review 时天然可见。白名单只能收窄，不能因为「测试红了」就无理由扩大。
 */
class TenantIsolationRulesTest {

    /** surefire 的工作目录是模块根（yichen-mall-server），所以要回上一层才是仓库根。 */
    private static final Path REPO_ROOT = Path.of("..");
    private static final Path MIGRATION_DIR =
            REPO_ROOT.resolve("yichen-mall-server/src/main/resources/db/migration");

    /** 规则 1：登录/选店两条链路必须在上下文里显式按租户查（见类注释）。 */
    private static final Set<String> HAND_WRITTEN_TENANT_WHITELIST = Set.of(
            "AuthService.java",
            "MemberAuthService.java");

    /** 规则 2：允许出现 {@code DEFAULT_TENANT_ID} 的位置——框架租户本体与平台级入口。 */
    private static final Set<String> PLATFORM_TENANT_WHITELIST = Set.of(
            "TenantContext.java",
            "TenantDirectory.java",
            "JwtUtil.java",
            "TenantService.java",
            "TenantExpireTask.java",
            "MallTenantController.java",
            "CartService.java");

    /** 规则 3：租户拦截器不允许被单条 SQL 关闭。 */
    private static final String INTERCEPTOR_IGNORE = "@InterceptorIgnore";

    private static final Pattern HAND_WRITTEN_TENANT =
            Pattern.compile("\\.eq\\(\\s*[A-Za-z0-9_]+::getTenantId");
    private static final Pattern CREATE_TABLE =
            Pattern.compile("CREATE TABLE(?:\\s+IF NOT EXISTS)?\\s+`?(\\w+)`?\\s*\\((.*?)\\n\\)\\s*[^;]*;",
                    Pattern.DOTALL);

    /** 允许没有 tenant_id 的平台级表；新增平台级表必须同时登记到 MybatisPlusConfig.IGNORE_TABLES。 */
    private static final Set<String> PLATFORM_TABLES = Set.of("sys_tenant");

    @Test
    void rule1NoHandWrittenTenantCondition() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path file : mainJavaFiles()) {
            if (HAND_WRITTEN_TENANT_WHITELIST.contains(file.getFileName().toString())) {
                continue;
            }
            for (String line : lines(file)) {
                if (HAND_WRITTEN_TENANT.matcher(line).find()) {
                    hits.add(file.getFileName() + ": " + line.trim());
                }
            }
        }
        assertTrue(hits.isEmpty(),
                "租户条件只能由 MyBatis-Plus 插件追加（契约 R1）。确需显式判断时把它加进白名单并说明理由：\n"
                        + String.join("\n", hits));
    }

    @Test
    void rule2NoHardCodedPlatformTenant() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path file : mainJavaFiles()) {
            if (PLATFORM_TENANT_WHITELIST.contains(file.getFileName().toString())) {
                continue;
            }
            String name = file.getFileName().toString();
            List<String> lines = lines(file);
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).contains("DEFAULT_TENANT_ID")) {
                    hits.add(name + ":" + (i + 1) + " " + lines.get(i).trim());
                }
            }
        }
        assertTrue(hits.isEmpty(),
                "业务代码不得硬编码平台自营租户（契约 R1），一律 TenantContext.getTenantId()：\n"
                        + String.join("\n", hits));
    }

    @Test
    void rule3NoTenantInterceptorBypass() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path file : mainJavaFiles()) {
            List<String> lines = lines(file);
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).contains(INTERCEPTOR_IGNORE)) {
                    hits.add(file.getFileName() + ":" + (i + 1));
                }
            }
        }
        assertTrue(hits.isEmpty(),
                "禁止用 @InterceptorIgnore 关闭租户隔离（契约 R4）；平台级表请登记 MybatisPlusConfig.IGNORE_TABLES：\n"
                        + String.join("\n", hits));
    }

    @Test
    void rule4EveryNewTableHasTenantColumn() throws IOException {
        List<String> hits = new ArrayList<>();
        List<Path> migrations;
        try (Stream<Path> stream = Files.list(MIGRATION_DIR)) {
            migrations = stream.filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
        assertTrue(!migrations.isEmpty(), "没找到迁移脚本目录：" + MIGRATION_DIR.toAbsolutePath());
        for (Path migration : migrations) {
            String sql = Files.readString(migration, StandardCharsets.UTF_8);
            Matcher matcher = CREATE_TABLE.matcher(sql);
            while (matcher.find()) {
                String table = matcher.group(1);
                if (PLATFORM_TABLES.contains(table)) {
                    continue;
                }
                if (!matcher.group(2).contains("tenant_id")) {
                    hits.add(migration.getFileName() + " 建表 " + table);
                }
            }
        }
        assertTrue(hits.isEmpty(),
                "业务表必须带 tenant_id（契约 R4），否则租户插件会直接报未知列：\n"
                        + String.join("\n", hits));
    }

    private List<Path> mainJavaFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        List<Path> modules;
        try (Stream<Path> stream = Files.list(REPO_ROOT)) {
            modules = stream.filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().startsWith("yichen-mall-"))
                    .toList();
        }
        for (Path module : modules) {
            Path source = module.resolve("src/main/java");
            if (!Files.isDirectory(source)) {
                continue;
            }
            try (Stream<Path> stream = Files.walk(source)) {
                stream.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
            }
        }
        assertTrue(files.size() > 100, "扫描到的源码过少，路径可能不对：" + files.size());
        return files;
    }

    private List<String> lines(Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }
}
