package com.yichen.mall.framework.audit.service;

import com.yichen.mall.framework.audit.entity.OperLog;
import com.yichen.mall.framework.audit.mapper.OperLogMapper;
import com.yichen.mall.framework.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 操作审计落库（M89）：脱敏、截断、独立事务、写失败只 warn。
 *
 * <p>三个刻意的选择：
 * <ul>
 *   <li>**旁路不改业务**：{@link #record} 内部把异常吞成 warn 日志——审计丢了可以补，
 *       业务被审计拖挂不行（同 {@code pms_stock_log} 的既有约定）。</li>
 *   <li>**独立事务**：业务抛异常回滚时，本次「失败操作」仍要留痕，所以必须 {@code REQUIRES_NEW}。</li>
 *   <li>**同步写**：异步线程拿不到 {@code TenantContext} / {@code LoginContext}（都是 ThreadLocal），
 *       会写成 {@code tenant_id=0} 的错行。</li>
 * </ul>
 */
@Service
public class OperLogService {

    private static final Logger log = LoggerFactory.getLogger(OperLogService.class);

    /** 敏感词：key 只要**包含**其中之一就整段替换为 ***（大小写不敏感）。 */
    private static final Set<String> SENSITIVE_KEYS =
            Set.of("password", "pwd", "secret", "token", "passwd", "credential");

    private static final int DETAIL_MAX = 1000;

    private static final int SUMMARY_MAX = 255;

    private static final int ERROR_MAX = 255;

    private final OperLogMapper operLogMapper;

    private final boolean enabled;

    public OperLogService(OperLogMapper operLogMapper,
                          @Value("${yichen.mall.audit.enabled:true}") boolean enabled) {
        this.operLogMapper = operLogMapper;
        this.enabled = enabled;
    }

    /** 落一行审计；失败只 warn，绝不外抛。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(OperLog row) {
        if (!enabled) {
            return;
        }
        try {
            row.setSummary(truncate(row.getSummary(), SUMMARY_MAX));
            row.setDetail(mask(row.getDetail()));
            row.setErrorMsg(truncate(row.getErrorMsg(), ERROR_MAX));
            row.setTargetNo(truncate(row.getTargetNo(), 64));
            row.setTenantId(TenantContext.getTenantId());
            if (row.getStatus() == null) {
                row.setStatus(1);
            }
            operLogMapper.insert(row);
        } catch (RuntimeException ex) {
            log.warn("写操作审计失败（不影响业务）：action={} target={} 原因={}",
                    row.getAction(), row.getTargetNo(), ex.toString());
        }
    }

    /**
     * 明细脱敏：按 {@code key=value} 分段，key 命中敏感词整段换成 {@code key=***}。
     *
     * <p>分段符统一按 {@code ;} 处理；value 里本身带分号的（如备注）会被拆成多段，
     * 但脱敏只关心 key，拆错也不影响安全边界。
     */
    public static String mask(String detail) {
        if (detail == null || detail.isBlank()) {
            return null;
        }
        String masked = Arrays.stream(detail.split(";"))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .map(OperLogService::maskPart)
                .collect(Collectors.joining("; "));
        return truncate(masked, DETAIL_MAX);
    }

    private static String maskPart(String part) {
        int eq = part.indexOf('=');
        if (eq <= 0) {
            return part;
        }
        String key = part.substring(0, eq).trim().toLowerCase();
        boolean sensitive = SENSITIVE_KEYS.stream().anyMatch(key::contains);
        return sensitive ? part.substring(0, eq) + "=***" : part;
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max - 1) + "…";
    }
}
