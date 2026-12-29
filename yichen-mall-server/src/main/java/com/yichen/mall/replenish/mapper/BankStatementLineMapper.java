package com.yichen.mall.replenish.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yichen.mall.replenish.entity.BankStatementLine;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 银行对账单逐行与「账内未勾流水」（M76）。五条口径：
 *
 * <ol>
 *   <li><b>有效流水判据与 {@code PaymentAccountMapper.selectDailyFlows} 同一批 WHERE</b>
 *       （回款 {@code status=1}、付款/费用/转账 {@code status=0}、{@code deleted=0}）——
 *       两份口径漂移就是「对账永远不平」；</li>
 *   <li><b>已勾判定按账户跨批次</b>：同一 {@code (source, refId)} 在该账户的任何批次里被勾过，
 *       都不再是候选（{@code EXISTS} 子查询，不建唯一键）；</li>
 *   <li><b>勾对/取消都是条件 UPDATE</b>：以影响行数 1 判定成功，0 行说明已被别处改过；</li>
 *   <li><b>候选与账有银无共用一份流水查询</b>：只是 {@code direction / amount} 参数可选；</li>
 *   <li><b>自定义 {@code @Select} 不走 MP 逻辑删除</b>：{@code deleted = 0} 必须手写。</li>
 * </ol>
 */
@Mapper
public interface BankStatementLineMapper extends BaseMapper<BankStatementLine> {

    /** 批次逐行（按日期升序、同日期按导入顺序）。 */
    @Select("""
            SELECT l.id, l.statement_id, l.txn_date, l.direction, l.amount, l.balance_after,
                   l.counterparty, l.summary, l.bank_txn_no, l.match_source, l.match_ref_id,
                   l.match_type, l.matched_at, l.matched_by
            FROM pms_bank_statement_line l
            WHERE l.deleted = 0 AND l.statement_id = #{statementId}
            ORDER BY l.txn_date ASC, l.id ASC
            """)
    List<BankStatementLineRow> selectLines(@Param("statementId") long statementId);

    /** 单行（勾对入口用）。 */
    @Select("""
            SELECT l.id, l.statement_id, l.txn_date, l.direction, l.amount, l.balance_after,
                   l.counterparty, l.summary, l.bank_txn_no, l.match_source, l.match_ref_id,
                   l.match_type, l.matched_at, l.matched_by
            FROM pms_bank_statement_line l
            WHERE l.deleted = 0 AND l.id = #{id}
            """)
    BankStatementLineRow selectLine(@Param("id") long id);

    /** 批次行数（与 {@code line_count} 校验用）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_bank_statement_line l
            WHERE l.deleted = 0 AND l.statement_id = #{statementId}
            """)
    long countLines(@Param("statementId") long statementId);

    /** 已勾行数（详情与列表同一口径，现算）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_bank_statement_line l
            WHERE l.deleted = 0 AND l.statement_id = #{statementId} AND l.match_source IS NOT NULL
            """)
    long countMatched(@Param("statementId") long statementId);

    /** 同批次内银行流水号是否重复（空值不参与，调用方先判空）。 */
    @Select("""
            SELECT COUNT(*) FROM pms_bank_statement_line l
            WHERE l.deleted = 0 AND l.statement_id = #{statementId} AND l.bank_txn_no = #{bankTxnNo}
            """)
    long countBankTxnNo(@Param("statementId") long statementId, @Param("bankTxnNo") String bankTxnNo);

    /** 该账内流水是否已被该账户的任何批次勾过（{@code excludeLineId} 为勾对时的自身）。 */
    @Select("""
            SELECT COUNT(*)
            FROM pms_bank_statement_line l
            JOIN pms_bank_statement b ON b.id = l.statement_id AND b.deleted = 0
            WHERE l.deleted = 0 AND l.match_source = #{source} AND l.match_ref_id = #{refId}
              AND b.account_id = #{accountId}
              AND (#{excludeLineId} IS NULL OR l.id <> #{excludeLineId})
            """)
    long countMatchedGlobally(@Param("accountId") long accountId, @Param("source") int source,
                              @Param("refId") long refId, @Param("excludeLineId") Long excludeLineId);

    /** 勾对：只在未勾时生效（条件更新，0 行由上层报「已被勾对」）。 */
    @Update("""
            UPDATE pms_bank_statement_line
            SET match_source = #{source}, match_ref_id = #{refId}, match_type = #{matchType},
                matched_at = #{matchedAt}, matched_by = #{matchedBy}
            WHERE id = #{id} AND deleted = 0 AND match_source IS NULL
            """)
    int markMatched(@Param("id") long id, @Param("source") int source, @Param("refId") long refId,
                    @Param("matchType") int matchType, @Param("matchedAt") LocalDateTime matchedAt,
                    @Param("matchedBy") String matchedBy);

    /** 取消勾对：只在已勾时生效。 */
    @Update("""
            UPDATE pms_bank_statement_line
            SET match_source = NULL, match_ref_id = NULL, match_type = NULL,
                matched_at = NULL, matched_by = NULL
            WHERE id = #{id} AND deleted = 0 AND match_source IS NOT NULL
            """)
    int clearMatch(@Param("id") long id);

    /**
     * 账户在该窗口内「有效且未被勾」的账内流水（M76 唯一一份）。
     *
     * <p>自动勾对传 {@code direction + amount} 缩小候选，明细页的「账有银无」段不传（全量），
     * 同一份 WHERE 保证「候选」与「未达」不会自相矛盾。
     */
    @Select("<script>SELECT * FROM (" + AccountFlowRow.UNION_SQL
            + """
            ) t
            WHERE t.occurred_at >= #{from} AND t.occurred_at &lt; #{to}
              AND (t.source = 1 OR (t.source IN (2, 3, 4) AND t.status = 0))
              AND NOT EXISTS (
                    SELECT 1 FROM pms_bank_statement_line l
                    JOIN pms_bank_statement b ON b.id = l.statement_id AND b.deleted = 0
                    WHERE l.deleted = 0 AND l.match_source = t.source AND l.match_ref_id = t.ref_id
                      AND b.account_id = #{accountId})
            <if test="direction != null"> AND t.direction = #{direction} </if>
            <if test="amount != null"> AND t.amount = #{amount} </if>
            <if test="source != null"> AND t.source = #{source} </if>
            ORDER BY t.occurred_at ASC, t.source ASC, t.ref_id ASC
            LIMIT #{limit}
            </script>
            """)
    List<AccountFlowRow> selectOpenFlows(@Param("accountId") long accountId,
                                         @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                         @Param("direction") Integer direction,
                                         @Param("amount") BigDecimal amount,
                                         @Param("source") Integer source,
                                         @Param("limit") int limit);
}
