package com.yichen.mall.consistency.mapper;

import com.yichen.mall.consistency.ConsistencyChecks;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.SelectProvider;

import java.util.List;
import java.util.Map;

/**
 * 一致性巡检的只读 Mapper（M92）。
 *
 * <p>15 项检查的 SQL 全部是「按编码取常量」，因此这里只留两个方法 + 一个 SQL Provider，
 * 而不是 30 个 {@code @Select} 方法：口径的唯一来源在 {@link ConsistencyChecks}，加项只改那一处。
 *
 * <p>三个参数喂给全部 SQL：只有 {@code ORDER_TIMEOUT_LEAK}（{@code #{timeoutMinutes}}）与
 * {@code IDEMPOTENCY_STUCK}（{@code #{stuckMinutes}}）真正用到，其余项 SQL 里没有占位符、
 * MyBatis 不会绑定多余参数，因此共用一套签名是安全的。
 *
 * <p>结果集一律 {@code Map}：每项样本列不同（单号、件数、差额……），用记录类要为 15 项各写一个 DTO，
 * 而页面就是动态渲染列名。
 */
@Mapper
public interface ConsistencyMapper {

    /** 违规条数。 */
    @SelectProvider(type = ConsistencySqlProvider.class, method = "countSql")
    long count(@Param("code") String code,
               @Param("timeoutMinutes") int timeoutMinutes,
               @Param("stuckMinutes") int stuckMinutes);

    /** 前 5 条样本（列名即页面表头）。 */
    @SelectProvider(type = ConsistencySqlProvider.class, method = "sampleSql")
    List<Map<String, Object>> samples(@Param("code") String code,
                                      @Param("timeoutMinutes") int timeoutMinutes,
                                      @Param("stuckMinutes") int stuckMinutes);
}
