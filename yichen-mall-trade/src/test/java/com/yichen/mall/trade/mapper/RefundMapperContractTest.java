package com.yichen.mall.trade.mapper;

import com.yichen.mall.trade.enums.RefundStatus;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Mapper 与枚举的口径守门（M86）：{@code selectInProgressByOrderId} 的 SQL 白名单
 * 必须与 {@link RefundStatus#inProgress()} 完全一致。
 *
 * <p>背景：M86 之前 SQL 写的是 {@code IN (0, 4, 5, 6)}，漏了 8 待买家补款，
 * 而 Java 侧 {@code inProgress()} 含 WAIT_DIFF_PAY —— 换货单停在等补款时，
 * 「同一订单只允许一张进行中售后单」这条硬规则在 SQL 侧被悄悄放行。
 * 这条测试直接读注解 SQL，任何人再改白名单都会被拦住。
 */
class RefundMapperContractTest {

    @Test
    void inProgressWhitelistMatchesEnum() throws NoSuchMethodException {
        Select select = RefundMapper.class
                .getMethod("selectInProgressByOrderId", Long.class)
                .getAnnotation(Select.class);
        String sql = String.join(" ", select.value());

        Set<Integer> sqlCodes = parseInList(sql);
        Set<Integer> enumCodes = new LinkedHashSet<>();
        for (RefundStatus status : RefundStatus.values()) {
            if (status.inProgress()) {
                enumCodes.add(status.getCode());
            }
        }

        assertEquals(enumCodes, sqlCodes,
                "selectInProgressByOrderId 的 status 白名单必须等于 RefundStatus.inProgress()");
    }

    /** 解析 {@code status IN (0, 4, 5, 6, 8)} 里的码值。 */
    private Set<Integer> parseInList(String sql) {
        int start = sql.indexOf("IN (");
        int end = sql.indexOf(')', start);
        Set<Integer> codes = new LinkedHashSet<>();
        if (start < 0 || end < 0) {
            return codes;
        }
        Matcher matcher = Pattern.compile("\\d+").matcher(sql.substring(start, end));
        while (matcher.find()) {
            codes.add(Integer.parseInt(matcher.group()));
        }
        return codes;
    }
}
