package com.yichen.mall.framework.audit;

import com.yichen.mall.framework.audit.entity.OperLog;
import com.yichen.mall.framework.audit.service.OperLogService;
import com.yichen.mall.framework.security.LoginContext;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * {@link AuditAction} 的切面（M89）：业务方法执行完（成功或失败）落一行审计。
 *
 * <p>注意三点：
 * <ul>
 *   <li>**失败也记**：异常先落审计再原样抛回去，接口行为不变。</li>
 *   <li>**取上下文要在 finally 清**：{@link AuditContext} 是 ThreadLocal，线程池复用时不清会串到下一次请求。</li>
 *   <li>**不吞异常**：审计自己出错由 {@link OperLogService#record} 兜住，这里只负责组织数据。</li>
 * </ul>
 */
@Aspect
@Component
public class OperLogAspect {

    private static final Logger log = LoggerFactory.getLogger(OperLogAspect.class);

    private final OperLogService operLogService;

    public OperLogAspect(OperLogService operLogService) {
        this.operLogService = operLogService;
    }

    @Around("@annotation(audit)")
    public Object around(ProceedingJoinPoint joinPoint, AuditAction audit) throws Throwable {
        if (AuditContext.aggregating()) {
            // 上层动作（批量）已统一留痕，内层单条动作不再重复记一行
            return joinPoint.proceed();
        }
        // 先清一次：上一次请求若在异常路径漏清，这里不会把旧摘要记到本次
        AuditContext.clear();
        long startedAt = System.nanoTime();
        try {
            Object result = joinPoint.proceed();
            record(audit, startedAt, null);
            return result;
        } catch (Throwable ex) {
            record(audit, startedAt, ex);
            throw ex;
        } finally {
            AuditContext.clear();
        }
    }

    private void record(AuditAction audit, long startedAt, Throwable error) {
        try {
            AuditContext.Holder holder = AuditContext.peek();
            OperLog row = new OperLog();
            row.setModule(audit.module());
            row.setAction(audit.action());
            row.setActionName(audit.name());
            row.setTargetType(audit.targetType());
            if (holder != null) {
                row.setTargetId(holder.targetId());
                row.setTargetNo(holder.targetNo());
                row.setDetail(holder.detail());
            }
            row.setSummary(summaryOf(audit, holder));
            LoginContext.LoginUser user = LoginContext.get();
            if (user == null) {
                row.setOperatorName("system");
                row.setRole("SYSTEM");
            } else {
                row.setOperatorId(user.userId());
                row.setOperatorName(user.username() == null ? "system" : user.username());
                row.setRole(cap(user.role()));
            }
            ServletRequestAttributes attributes =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes != null) {
                HttpServletRequest request = attributes.getRequest();
                row.setRequestUri(cut(request.getRequestURI(), 255));
                row.setHttpMethod(request.getMethod());
            }
            row.setCostMs((int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - startedAt) / 1_000_000L));
            if (error == null) {
                row.setStatus(1);
            } else {
                row.setStatus(0);
                row.setErrorMsg(error.getClass().getSimpleName()
                        + (error.getMessage() == null ? "" : ": " + error.getMessage()));
            }
            operLogService.record(row);
        } catch (RuntimeException ex) {
            // 组织审计数据这一步本身出错，也绝不能影响业务
            log.warn("组织操作审计失败：action={} 原因={}", audit.action(), ex.toString());
        }
    }

    private static String summaryOf(AuditAction audit, AuditContext.Holder holder) {
        if (holder != null && holder.summary() != null && !holder.summary().isBlank()) {
            return holder.summary();
        }
        return audit.summary().isBlank() ? audit.name() : audit.summary();
    }

    private static String cap(String role) {
        if (role == null) {
            return "SYSTEM";
        }
        return role.length() > 16 ? role.substring(0, 16) : role;
    }

    private static String cut(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
