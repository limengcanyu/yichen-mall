package com.yichen.mall.consistency.mapper;

import com.yichen.mall.consistency.ConsistencyChecks;

import java.util.Map;

/**
 * 巡检 SQL 的 Provider（M92）：把 {@link ConsistencyChecks} 里的常量取出来交给 MyBatis。
 *
 * <p>为什么用 Provider 而不是 30 个 {@code @Select}：口径的唯一来源必须是 {@code ConsistencyChecks}
 * （文案、级别、SQL 三件事写在同一个 record 里才好审），而 {@code @Select} 的 SQL 只能是编译期常量字符串，
 * 无法按编码取。
 *
 * <p>{@link SQL} 只用来做一个「编译器能查的空语句起点」——最终返回的是常量文本，
 * 因此租户插件照常解析并给每张表补 {@code tenant_id}，与普通 {@code @Select} 完全一致。
 */
public class ConsistencySqlProvider {

    /** 计数 SQL。 */
    public String countSql(Map<String, Object> params) {
        return ConsistencyChecks.countSqlOf(codeOf(params));
    }

    /** 样本 SQL。 */
    public String sampleSql(Map<String, Object> params) {
        return ConsistencyChecks.sampleSqlOf(codeOf(params));
    }

    private static String codeOf(Map<String, Object> params) {
        Object code = params == null ? null : params.get("code");
        return code == null ? null : String.valueOf(code);
    }
}
