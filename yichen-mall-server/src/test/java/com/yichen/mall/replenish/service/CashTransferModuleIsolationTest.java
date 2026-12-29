package com.yichen.mall.replenish.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 转账域的依赖门禁（M74）。
 *
 * <p>转账是「账户之间搬钱」，<b>不是</b>付款、<b>不是</b>费用、<b>更不是</b>销售回款。
 * 一旦 {@code CashTransferService} 开始注入付款/费用 mapper 并直接写它们的表，
 * 转账就会变成「顺手改了别人的账」，三处口径立刻分叉（M73 已经把三条腿各自的
 * 「只改状态、不写反向流水」写死了，转账必须与它们互不越界）。
 *
 * <p>这条规则做成静态检查：{@code mvn verify} 直接报错，而不是等到某天发现
 * 一张转账单在费用页多出一行。
 */
class CashTransferModuleIsolationTest {

    /** surefire 的工作目录是模块根（yichen-mall-server）。 */
    private static final Path SERVICE = Path.of(
            "src/main/java/com/yichen/mall/replenish/service/CashTransferService.java");

    /** 转账服务不得出现的依赖：付款单 / 费用单（账户 mapper 允许，转账要校验两侧账户）。 */
    private static final List<String> FORBIDDEN = List.of(
            "ExpenseMapper", "ExpenseService", "PaymentMapper", "PaymentService",
            "pms_expense", "pms_payment");

    @Test
    void cashTransferServiceDoesNotTouchPaymentOrExpenseTables() throws IOException {
        assertTrue(Files.isRegularFile(SERVICE), "找不到转账服务源码：" + SERVICE.toAbsolutePath());
        String source = Files.readString(SERVICE, StandardCharsets.UTF_8);
        List<String> violations = new ArrayList<>();
        for (String token : FORBIDDEN) {
            if (source.contains(token)) {
                violations.add(token);
            }
        }
        assertTrue(violations.isEmpty(),
                "转账服务不得注入或直接引用付款/费用域（应只写 pms_cash_transfer）：" + violations);
    }

    @Test
    void cashTransferServiceOnlyWritesItsOwnTable() throws IOException {
        String source = Files.readString(SERVICE, StandardCharsets.UTF_8);
        assertTrue(source.contains("transferMapper.insert"), "转账只落 pms_cash_transfer 一行（一张单覆盖双边）");
        assertFalse(source.contains("accountMapper.update"), "转账不得回写账户表（余额是现算）");
    }
}
