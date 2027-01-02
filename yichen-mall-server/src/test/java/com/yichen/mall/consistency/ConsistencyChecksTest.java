package com.yichen.mall.consistency;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 巡检项注册表（M92）：15 项、只读、不手写 tenant、计数与样本口径同源。
 *
 * <p>这些断言值在于「加第 16 项时不会悄悄破坏约束」：只读是硬约束（巡检不能变成第二个写入口），
 * 不手写 {@code tenant_id} 是租户隔离纪律（R1），样本与计数必须查同一批表。
 */
class ConsistencyChecksTest {

    private static final Pattern TABLE = Pattern.compile("(?i)\\b(?:FROM|JOIN)\\s+([a-z_][a-z0-9_]*)");

    private static final Set<String> DOMAINS = Set.of(
            ConsistencyChecks.DOMAIN_ORDER, ConsistencyChecks.DOMAIN_STOCK, ConsistencyChecks.DOMAIN_POINT,
            ConsistencyChecks.DOMAIN_MKT, ConsistencyChecks.DOMAIN_PURCHASE, ConsistencyChecks.DOMAIN_FINANCE,
            ConsistencyChecks.DOMAIN_SYSTEM);

    @Test
    void hasFifteenChecksWithUniqueCodes() {
        List<ConsistencyChecks.Check> all = ConsistencyChecks.all();
        assertEquals(15, all.size(), "15 项检查，加项时同步改设计文档与页面");

        Set<String> codes = new HashSet<>();
        for (ConsistencyChecks.Check check : all) {
            assertTrue(codes.add(check.code()), "编码重复：" + check.code());
            assertTrue(check.code().matches("^[A-Z][A-Z0-9_]{3,40}$"), "编码格式不对：" + check.code());
            assertEquals(check.code().toUpperCase(Locale.ROOT), check.code());
        }
        Set<String> expected = new LinkedHashSet<>(List.of(
                "ORDER_REFUND_OVER", "REFUND_AMOUNT_MISMATCH", "REFUND_IN_PROGRESS_DUP",
                "STOCK_NEGATIVE", "STOCK_LOCK_OVER", "STOCKTAKE_DIFF_NO_LOG",
                "POINT_BALANCE_MISMATCH", "POINT_LOCKED_MISMATCH", "COUPON_ISSUED_MISMATCH",
                "ORDER_SHIP_NO_TIME", "ORDER_TIMEOUT_LEAK", "PACKAGE_OVER_SHIP",
                "REPLENISH_QTY_MISMATCH", "PREPAY_OVER_USED", "IDEMPOTENCY_STUCK"));
        assertEquals(expected, codes, "编码集合是与文档、e2e 共用的契约，改名要三处一起改");
    }

    @Test
    void everyCheckCarriesCompleteMetadata() {
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            assertFalse(check.title().isBlank(), check.code() + " 缺中文名");
            assertFalse(check.description().isBlank(), check.code() + " 缺口径说明");
            assertFalse(check.hint().isBlank(), check.code() + " 缺处理指引");
            assertTrue(DOMAINS.contains(check.domain()), check.code() + " 领域分组非法：" + check.domain());
            assertTrue(check.severity() >= 1 && check.severity() <= 3,
                    check.code() + " 级别必须是 1/2/3");
            assertEquals(ConsistencyChecks.severityLabel(check.severity()),
                    switch (check.severity()) {
                        case 1 -> "高";
                        case 2 -> "中";
                        default -> "低";
                    });
        }
    }

    @Test
    void bothSqlsAreReadOnly() {
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            assertTrue(normalize(check.countSql()).startsWith("SELECT"), check.code() + " 计数 SQL 不是 SELECT");
            assertTrue(normalize(check.sampleSql()).startsWith("SELECT"), check.code() + " 样本 SQL 不是 SELECT");
            for (String forbidden : List.of("UPDATE ", "DELETE ", "INSERT ", "TRUNCATE ", "ALTER ")) {
                assertFalse(normalize(check.countSql()).toUpperCase(Locale.ROOT).contains(forbidden),
                        check.code() + " 计数 SQL 含写语句：" + forbidden);
                assertFalse(normalize(check.sampleSql()).toUpperCase(Locale.ROOT).contains(forbidden),
                        check.code() + " 样本 SQL 含写语句：" + forbidden);
            }
        }
    }

    @Test
    void neitherSqlHardcodesTenantId() {
        // 租户插件会改写每一张表（含派生表与子查询），手写 tenant 条件会与它打架（R1）
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            assertFalse(normalize(check.countSql()).toLowerCase(Locale.ROOT).contains("tenant_id"),
                    check.code() + " 计数 SQL 手写了 tenant_id");
            assertFalse(normalize(check.sampleSql()).toLowerCase(Locale.ROOT).contains("tenant_id"),
                    check.code() + " 样本 SQL 手写了 tenant_id");
        }
    }

    @Test
    void countSqlHasNoLimitAndSampleLimitsFive() {
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            assertFalse(normalize(check.countSql()).toUpperCase(Locale.ROOT).contains("LIMIT"),
                    check.code() + " 计数 SQL 不该有 LIMIT（否则条数被截断）");
            assertTrue(normalize(check.sampleSql()).toUpperCase(Locale.ROOT).endsWith("LIMIT 5"),
                    check.code() + " 样本 SQL 必须以 LIMIT 5 结尾");
        }
    }

    @Test
    void countAndSampleLookAtSameTables() {
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            Set<String> countTables = tablesOf(check.countSql());
            Set<String> sampleTables = tablesOf(check.sampleSql());
            assertEquals(countTables, sampleTables,
                    check.code() + " 计数与样本查的表不一致，口径会漂移");
            assertFalse(countTables.isEmpty(), check.code() + " 没解析到任何表");
        }
    }

    @Test
    void logicalDeleteIsWrittenExplicitly() {
        // 注解 SQL 不走 MyBatis-Plus 的 deleted = 0 自动拼接，每张业务表都要自己带
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            assertTrue(normalize(check.countSql()).toLowerCase(Locale.ROOT).contains("deleted = 0"),
                    check.code() + " 计数 SQL 缺 deleted = 0");
            assertTrue(normalize(check.sampleSql()).toLowerCase(Locale.ROOT).contains("deleted = 0"),
                    check.code() + " 样本 SQL 缺 deleted = 0");
        }
    }

    @Test
    void lookupByCode() {
        assertNotNull(ConsistencyChecks.of("STOCK_NEGATIVE"));
        assertNull(ConsistencyChecks.of("NOPE"));
        assertNull(ConsistencyChecks.of(null));
        assertTrue(ConsistencyChecks.countSqlOf("NOPE").contains("SELECT 0"), "未知编码兜底为恒 0");
        assertTrue(ConsistencyChecks.sampleSqlOf("NOPE").contains("WHERE 1 = 0"));
    }

    @Test
    void domainLabelsAreChinese() {
        assertEquals("订单与售后", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_ORDER));
        assertEquals("库存", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_STOCK));
        assertEquals("积分与券", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_POINT));
        assertEquals("营销", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_MKT));
        assertEquals("采购", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_PURCHASE));
        assertEquals("财务", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_FINANCE));
        assertEquals("系统", ConsistencyChecks.domainLabel(ConsistencyChecks.DOMAIN_SYSTEM));
        assertEquals("mkt-unknown", ConsistencyChecks.domainLabel("mkt-unknown"));
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private static Set<String> tablesOf(String sql) {
        Set<String> tables = new HashSet<>();
        Matcher matcher = TABLE.matcher(sql);
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return tables;
    }
}
