package com.yichen.mall.consistency.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.consistency.ConsistencyChecks;
import com.yichen.mall.consistency.mapper.ConsistencyMapper;
import com.yichen.mall.consistency.dto.ConsistencyViews;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一致性巡检服务（M92）：把 15 项检查跑一遍，汇总成一份报告。
 *
 * <p>三条实现约定：
 * <ol>
 *   <li><b>逐项 try/catch</b>：某一项 SQL 抛错（表结构漂移、锁等待超时）不拖垮整轮，
 *       该项记 {@code error}、{@code count} 留 {@code null}，其余 14 项照常出结果——
 *       巡检的价值是「其余项还能报」，不是全有或全无。</li>
 *   <li><b>未知编码整单拒绝</b>：前端传了拼错的编码时要立刻报错，而不是静默跳过让人觉得「都通过了」。</li>
 *   <li><b>阈值随配置走</b>：{@code ORDER_TIMEOUT_LEAK} 的判定线是「关单阈值 × 倍数」、
 *       {@code IDEMPOTENCY_STUCK} 是「占位超过 N 分钟」，两者都写进该项目的 {@code description} 尾巴，
 *       页面不用自己解释。</li>
 * </ol>
 *
 * <p>服务只读：不改任何业务表、不写巡检结果（历史看 M88 的任务台账）。
 */
@Service
public class ConsistencyService {

    private static final Logger log = LoggerFactory.getLogger(ConsistencyService.class);

    private final ConsistencyMapper mapper;
    private final int timeoutFactor;
    private final int stuckMinutes;
    private final int orderTimeoutMinutes;

    public ConsistencyService(ConsistencyMapper mapper,
                              @Value("${yichen.mall.consistency.timeout-factor:2}") int timeoutFactor,
                              @Value("${yichen.mall.consistency.stuck-minutes:60}") int stuckMinutes,
                              @Value("${yichen.mall.order.timeout-minutes:30}") int orderTimeoutMinutes) {
        this.mapper = mapper;
        this.timeoutFactor = Math.max(1, timeoutFactor);
        this.stuckMinutes = Math.max(1, stuckMinutes);
        this.orderTimeoutMinutes = Math.max(1, orderTimeoutMinutes);
    }

    /** 15 项清单（不含结果），页面先渲染骨架。 */
    public List<ConsistencyViews.ItemView> items() {
        List<ConsistencyViews.ItemView> views = new ArrayList<>();
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            views.add(itemOf(check));
        }
        return views;
    }

    /**
     * 跑一次巡检。
     *
     * @param codes 指定检查项；{@code null} 或空表示全跑。含未知编码抛业务错误
     */
    public ConsistencyViews.Report run(List<String> codes) {
        List<ConsistencyChecks.Check> selected = selectedOf(codes);
        int timeoutMinutes = orderTimeoutMinutes * timeoutFactor;
        long begin = System.nanoTime();
        LocalDateTime ranAt = LocalDateTime.now();

        List<ConsistencyViews.CheckView> results = new ArrayList<>(selected.size());
        for (ConsistencyChecks.Check check : selected) {
            results.add(checkOne(check, timeoutMinutes));
        }

        int passed = 0;
        int violated = 0;
        int failed = 0;
        for (ConsistencyViews.CheckView view : results) {
            if (view.failed()) {
                failed++;
            } else if (view.violated()) {
                violated++;
            } else {
                passed++;
            }
        }
        long elapsedMs = (System.nanoTime() - begin) / 1_000_000L;
        return new ConsistencyViews.Report(ranAt, elapsedMs, results.size(), passed, violated, failed, results);
    }

    /** 全跑一遍，只要「发现违规的项数」——定时任务的影响数用它。 */
    public int violatedCount() {
        return run(null).violated();
    }

    private ConsistencyViews.CheckView checkOne(ConsistencyChecks.Check check, int timeoutMinutes) {
        try {
            long count = mapper.count(check.code(), timeoutMinutes, stuckMinutes);
            List<Map<String, Object>> samples = count > 0
                    ? mapper.samples(check.code(), timeoutMinutes, stuckMinutes)
                    : List.of();
            return viewOf(check, count, samples, null);
        } catch (RuntimeException e) {
            String reason = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            log.warn("一致性检查项 {} 执行失败：{}", check.code(), reason);
            return viewOf(check, null, List.of(), truncate(reason));
        }
    }

    private List<ConsistencyChecks.Check> selectedOf(List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return ConsistencyChecks.all();
        }
        Set<String> wanted = new LinkedHashSet<>();
        for (String code : codes) {
            if (code == null || code.isBlank()) {
                continue;
            }
            String normalized = code.trim().toUpperCase();
            if (ConsistencyChecks.of(normalized) == null) {
                throw new BizException(ResultCode.BIZ_ERROR.getCode(), "未知检查项：" + code);
            }
            wanted.add(normalized);
        }
        if (wanted.isEmpty()) {
            return ConsistencyChecks.all();
        }
        List<ConsistencyChecks.Check> selected = new ArrayList<>(wanted.size());
        for (ConsistencyChecks.Check check : ConsistencyChecks.all()) {
            if (wanted.contains(check.code())) {
                selected.add(check);
            }
        }
        return selected;
    }

    private ConsistencyViews.ItemView itemOf(ConsistencyChecks.Check check) {
        return new ConsistencyViews.ItemView(check.code(), check.title(), check.domain(),
                ConsistencyChecks.domainLabel(check.domain()), check.severity(),
                ConsistencyChecks.severityLabel(check.severity()),
                descriptionOf(check), check.hint());
    }

    private ConsistencyViews.CheckView viewOf(ConsistencyChecks.Check check, Long count,
                                              List<Map<String, Object>> samples, String error) {
        return new ConsistencyViews.CheckView(check.code(), check.title(), check.domain(),
                ConsistencyChecks.domainLabel(check.domain()), check.severity(),
                ConsistencyChecks.severityLabel(check.severity()), descriptionOf(check), check.hint(),
                count, samples, error);
    }

    /** 阈值随配置进描述：页面不自己拼「多久算超时」。 */
    private String descriptionOf(ConsistencyChecks.Check check) {
        if ("ORDER_TIMEOUT_LEAK".equals(check.code())) {
            return check.description() + "（当前判定线：待支付超过 "
                    + (orderTimeoutMinutes * timeoutFactor) + " 分钟）";
        }
        if ("IDEMPOTENCY_STUCK".equals(check.code())) {
            return check.description() + "（当前判定线：占位超过 " + stuckMinutes + " 分钟）";
        }
        return check.description();
    }

    private static String truncate(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500);
    }
}
