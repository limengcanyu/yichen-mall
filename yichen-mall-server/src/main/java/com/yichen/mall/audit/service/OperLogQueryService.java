package com.yichen.mall.audit.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yichen.mall.audit.dto.OperLogViews;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.common.api.PageQuery;
import com.yichen.mall.common.api.PageResult;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.audit.entity.OperLog;
import com.yichen.mall.framework.audit.mapper.OperLogMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 操作审计的查询与导出（M89）：纯读，唯一写入口是 {@code OperLogService.record}。
 *
 * <p>三条口径：
 * <ul>
 *   <li>区间只认 1/7/30/90，非法回落 7（同既有列表口径）；</li>
 *   <li>**列表与导出共用同一个 wrapper 构造**——M88 在 {@code page()} 漏 {@code order by} 上刚踩过，
 *       列表退化成插入序、同秒多条翻页会重复或漏行；</li>
 *   <li>聚合在 Java 里做：审计行一天几十条，没必要为「按模块计数」再写一条 SQL，
 *       也避免只读聚合的空集 {@code NULL} 坑（M68/M77 都踩过）。</li>
 * </ul>
 */
@Service
public class OperLogQueryService {

    public static final int MAX_EXPORT_ROWS = 20000;

    private static final int DEFAULT_DAYS = 7;

    private static final List<Integer> DAY_OPTIONS = List.of(1, 7, 30, 90);

    private static final String BOM = "\uFEFF";

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final OperLogMapper operLogMapper;

    public OperLogQueryService(OperLogMapper operLogMapper) {
        this.operLogMapper = operLogMapper;
    }

    /** 分页查询（按 created_at desc, id desc）。 */
    public PageResult<OperLogViews.ListView> page(OperLogViews.Query query) {
        OperLogViews.Query q = normalize(query);
        long pageNo = PageQuery.pageNo(q.pageNo());
        long pageSize = PageQuery.pageSize(q.pageSize(), 20);
        Page<OperLog> page = operLogMapper.selectPage(new Page<>(pageNo, pageSize), orderedWrapperOf(q));
        List<OperLogViews.ListView> records = page.getRecords().stream().map(this::viewOf).toList();
        return PageResult.of(page.getTotal(), records);
    }

    /** 概览：五数 + 模块分布 + 操作人排行（前 5）。 */
    public OperLogViews.SummaryView summary(int days) {
        int span = daysOf(days);
        List<OperLog> rows = operLogMapper.selectList(wrapperOf(
                new OperLogViews.Query(null, null, null, null, null, null, null, span, 1, 1)));
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        long failed = 0;
        long todayTotal = 0;
        Map<String, long[]> byModule = new LinkedHashMap<>();
        Map<String, long[]> byOperator = new LinkedHashMap<>();
        for (OperLog row : rows) {
            boolean isFailed = row.getStatus() != null && row.getStatus() == 0;
            if (isFailed) {
                failed++;
            }
            if (row.getCreatedAt() != null && !row.getCreatedAt().isBefore(todayStart)) {
                todayTotal++;
            }
            long[] moduleStat = byModule.computeIfAbsent(row.getModule(), key -> new long[2]);
            moduleStat[0]++;
            if (isFailed) {
                moduleStat[1]++;
            }
            long[] operatorStat = byOperator.computeIfAbsent(row.getOperatorName(), key -> new long[2]);
            operatorStat[0]++;
            if (isFailed) {
                operatorStat[1]++;
            }
        }
        List<OperLogViews.ModuleStatView> modules = new ArrayList<>();
        byModule.forEach((code, stat) -> modules.add(new OperLogViews.ModuleStatView(
                code, OperModules.nameOf(code), stat[0], stat[1])));
        modules.sort(Comparator.comparingLong(OperLogViews.ModuleStatView::count).reversed()
                .thenComparing(OperLogViews.ModuleStatView::module));
        List<OperLogViews.OperatorStatView> operators = new ArrayList<>();
        byOperator.forEach((name, stat) -> operators.add(
                new OperLogViews.OperatorStatView(name, stat[0], stat[1])));
        operators.sort(Comparator.comparingLong(OperLogViews.OperatorStatView::count).reversed()
                .thenComparing(OperLogViews.OperatorStatView::operatorName));
        List<OperLogViews.OperatorStatView> top = operators.size() <= 5
                ? operators : operators.subList(0, 5);
        return new OperLogViews.SummaryView(span, rows.size(), failed, operators.size(), todayTotal,
                modules, top, LocalDateTime.now());
    }

    /** 动作清单：库里出现过的动作（含次数），按模块固定顺序 → 次数降序 → 动作码。 */
    public List<OperLogViews.ActionView> actions(int days) {
        int span = daysOf(days);
        List<OperLog> rows = operLogMapper.selectList(wrapperOf(
                new OperLogViews.Query(null, null, null, null, null, null, null, span, 1, 1)));
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, OperLog> sample = new LinkedHashMap<>();
        for (OperLog row : rows) {
            counts.computeIfAbsent(row.getAction(), key -> new long[1])[0]++;
            sample.putIfAbsent(row.getAction(), row);
        }
        List<String> moduleOrder = OperModules.codes();
        List<OperLogViews.ActionView> views = new ArrayList<>();
        counts.forEach((action, stat) -> {
            OperLog row = sample.get(action);
            views.add(new OperLogViews.ActionView(row.getModule(), OperModules.nameOf(row.getModule()),
                    action, row.getActionName(), row.getTargetType(), stat[0]));
        });
        views.sort(Comparator
                .comparingInt((OperLogViews.ActionView view) -> indexOf(moduleOrder, view.module()))
                .thenComparing(Comparator.comparingLong(OperLogViews.ActionView::count).reversed())
                .thenComparing(OperLogViews.ActionView::action));
        return views;
    }

    /** 导出 12 列 CSV（带 BOM），超 {@value #MAX_EXPORT_ROWS} 行拒绝。 */
    public byte[] export(OperLogViews.Query query) {
        OperLogViews.Query q = normalize(query);
        long total = operLogMapper.selectCount(wrapperOf(q));
        if (total > MAX_EXPORT_ROWS) {
            throw new BizException(ResultCode.BIZ_ERROR.getCode(),
                    "导出行数超过 " + MAX_EXPORT_ROWS + " 行，请缩小时间范围后再导出");
        }
        StringBuilder sb = new StringBuilder(BOM);
        sb.append("createdAt,moduleName,actionName,operatorName,role,targetType,targetNo,"
                + "summary,status,errorMsg,requestUri,costMs\n");
        for (OperLog row : operLogMapper.selectList(orderedWrapperOf(q))) {
            sb.append(cell(row.getCreatedAt() == null ? null : TIME.format(row.getCreatedAt()))).append(',')
                    .append(cell(OperModules.nameOf(row.getModule()))).append(',')
                    .append(cell(row.getActionName())).append(',')
                    .append(cell(row.getOperatorName())).append(',')
                    .append(cell(row.getRole())).append(',')
                    .append(cell(row.getTargetType())).append(',')
                    .append(cell(row.getTargetNo())).append(',')
                    .append(cell(row.getSummary())).append(',')
                    .append(cell(row.getStatus() != null && row.getStatus() == 1 ? "成功" : "失败")).append(',')
                    .append(cell(row.getErrorMsg())).append(',')
                    .append(cell(row.getRequestUri())).append(',')
                    .append(cell(row.getCostMs() == null ? "" : String.valueOf(row.getCostMs())))
                    .append('\n');
        }
        return sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private OperLogViews.ListView viewOf(OperLog row) {
        return new OperLogViews.ListView(row.getId(), row.getModule(), OperModules.nameOf(row.getModule()),
                row.getAction(), row.getActionName(),
                row.getOperatorId(), row.getOperatorName(), row.getRole(),
                row.getTargetType(), row.getTargetId(), row.getTargetNo(),
                row.getSummary(), row.getDetail(), row.getRequestUri(), row.getHttpMethod(),
                row.getStatus() == null ? 1 : row.getStatus(), row.getErrorMsg(),
                row.getCostMs() == null ? 0 : row.getCostMs(), row.getCreatedAt());
    }

    private LambdaQueryWrapper<OperLog> wrapperOf(OperLogViews.Query q) {
        LambdaQueryWrapper<OperLog> wrapper = new LambdaQueryWrapper<>();
        String module = trimToNull(q.module());
        String action = trimToNull(q.action());
        String operator = trimToNull(q.operator());
        String targetType = trimToNull(q.targetType());
        String targetNo = trimToNull(q.targetNo());
        String keyword = trimToNull(q.keyword());
        if (module != null) {
            wrapper.eq(OperLog::getModule, module);
        }
        if (action != null) {
            wrapper.eq(OperLog::getAction, action);
        }
        if (operator != null) {
            wrapper.eq(OperLog::getOperatorName, operator);
        }
        if (targetType != null) {
            wrapper.eq(OperLog::getTargetType, targetType);
        }
        if (targetNo != null) {
            wrapper.eq(OperLog::getTargetNo, targetNo);
        }
        if (keyword != null) {
            String like = keyword.length() > 32 ? keyword.substring(0, 32) : keyword;
            wrapper.and(inner -> inner.like(OperLog::getSummary, like)
                    .or().like(OperLog::getTargetNo, like));
        }
        Integer status = q.status();
        if (status != null && (status == 0 || status == 1)) {
            wrapper.eq(OperLog::getStatus, status);
        }
        wrapper.ge(OperLog::getCreatedAt, LocalDateTime.now().minusDays(daysOf(q.days())));
        return wrapper;
    }

    /** 列表与导出共用同一排序（M88 的教训：排序只写在导出里，列表就退化成插入序）。 */
    private LambdaQueryWrapper<OperLog> orderedWrapperOf(OperLogViews.Query q) {
        return wrapperOf(q).orderByDesc(OperLog::getCreatedAt).orderByDesc(OperLog::getId);
    }

    private OperLogViews.Query normalize(OperLogViews.Query q) {
        if (q == null) {
            return new OperLogViews.Query(null, null, null, null, null, null, null,
                    DEFAULT_DAYS, 1, 20);
        }
        return new OperLogViews.Query(q.module(), q.action(), q.operator(), q.targetType(),
                q.targetNo(), q.keyword(), q.status(), daysOf(q.days()), q.pageNo(), q.pageSize());
    }

    private static int daysOf(int days) {
        return DAY_OPTIONS.contains(days) ? days : DEFAULT_DAYS;
    }

    private static int indexOf(List<String> order, String module) {
        int index = order.indexOf(module);
        return index < 0 ? order.size() : index;
    }

    private static String trimToNull(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** CSV 单元格：一律加引号并转义内部引号（同既有导出的 cell 写法）。 */
    private static String cell(String value) {
        return "\"" + (value == null ? "" : value.replace("\"", "\"\"")) + "\"";
    }
}
