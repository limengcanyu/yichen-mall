package com.yichen.mall.payment;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 支付模块的依赖方向门禁（M73）。
 *
 * <p>回款归户要用到资金账户，但账户域在 {@code yichen-mall-server}；{@code payment → server}
 * 的反向依赖会形成循环依赖（server 已依赖 payment）。所以约定：payment 只认
 * {@code com.yichen.mall.payment.spi.PayAccountResolver} 接口，实现由 server 提供。
 *
 * <p>这条规则做成静态检查——一旦有人在 payment 里直接 import 账户域并注入它的 mapper，
 * {@code mvn verify} 直接报错，而不是等到启动时循环依赖才发现。
 */
class PaymentModuleIsolationTest {

    /** surefire 的工作目录是模块根（yichen-mall-payment）。 */
    private static final Path MAIN_SRC = Path.of("src/main/java");

    /** 禁止 payment 直接引用的包前缀：账户域所在的 server 模块。 */
    private static final List<String> FORBIDDEN_PREFIXES = List.of("com.yichen.mall.replenish");

    @Test
    void paymentModuleDoesNotImportReplenishPackages() throws IOException {
        assertTrue(Files.isDirectory(MAIN_SRC), "找不到 payment 模块源码目录：" + MAIN_SRC.toAbsolutePath());
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MAIN_SRC)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                for (String prefix : FORBIDDEN_PREFIXES) {
                    if (source.contains("import " + prefix)) {
                        violations.add(MAIN_SRC.relativize(file) + " → " + prefix);
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "payment 模块不得依赖账户域（应改用 spi.PayAccountResolver），违规：" + violations);
    }

    @Test
    void paymentModuleKeepsResolveSpi() {
        Path spi = MAIN_SRC.resolve("com/yichen/mall/payment/spi/PayAccountResolver.java");
        assertTrue(Files.isRegularFile(spi), "回款归户 SPI 应存在于：" + spi);
    }
}
