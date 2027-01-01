package com.yichen.mall.framework.audit;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.entity.OperLog;
import com.yichen.mall.framework.audit.service.OperLogService;
import com.yichen.mall.framework.security.LoginContext;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审计切面语义（M89）：成功与失败都留痕、异常原样抛出、上下文必清、批量抑制内层动作。
 *
 * <p>这里刻意不启动 Spring：切面逻辑全部是「组织数据 + 交给 OperLogService」，
 * 用 mock 比 {@code @SpringBootTest} 更能证明「异常路径也写审计」。
 */
class OperLogAspectTest {

    private OperLogService operLogService;
    private OperLogAspect aspect;
    private ProceedingJoinPoint joinPoint;

    @BeforeEach
    void setUp() throws Exception {
        operLogService = mock(OperLogService.class);
        aspect = new OperLogAspect(operLogService);
        joinPoint = mock(ProceedingJoinPoint.class);
        LoginContext.set(new LoginContext.LoginUser(1L, "admin", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
        AuditContext.clear();
    }

    @Test
    void successRecordsStatusOne() throws Throwable {
        when(joinPoint.proceed()).thenAnswer(invocation -> {
            AuditContext.summary("把「SP001-0001」库存从 50 调成 45（DELTA -5）");
            AuditContext.target(9L, "SP001-0001");
            AuditContext.detail("stockBefore", 50);
            return "ok";
        });

        Object result = aspect.around(joinPoint, action());

        assertEquals("ok", result);
        OperLog saved = captured();
        assertEquals(1, saved.getStatus());
        assertEquals("stock.adjust", saved.getAction());
        assertEquals("调库存", saved.getActionName());
        assertEquals(OperModules.STOCK, saved.getModule());
        assertEquals("sku", saved.getTargetType());
        assertEquals(9L, saved.getTargetId());
        assertEquals("SP001-0001", saved.getTargetNo());
        assertTrue(saved.getSummary().startsWith("把「SP001-0001」库存"));
        assertEquals("stockBefore=50", saved.getDetail());
        assertEquals(1L, saved.getOperatorId());
        assertEquals("admin", saved.getOperatorName());
        assertEquals("ADMIN", saved.getRole());
        assertTrue(saved.getCostMs() >= 0);
        assertNull(saved.getErrorMsg());
    }

    @Test
    void failureRecordsStatusZeroAndRethrows() throws Throwable {
        when(joinPoint.proceed()).thenThrow(new BizException("库存不足，当前可用 3"));

        BizException thrown = assertThrows(BizException.class, () -> aspect.around(joinPoint, action()));

        assertEquals("库存不足，当前可用 3", thrown.getMessage());
        OperLog saved = captured();
        assertEquals(0, saved.getStatus());
        assertTrue(saved.getErrorMsg().startsWith("BizException: 库存不足"));
    }

    @Test
    void clearsContextAfterRun() throws Throwable {
        when(joinPoint.proceed()).thenReturn("ok");
        AuditContext.summary("上一次请求的摘要");

        aspect.around(joinPoint, action());

        assertNull(AuditContext.peek());
    }

    @Test
    void aggregateSuppressesInnerAction() throws Throwable {
        when(joinPoint.proceed()).thenAnswer(invocation -> {
            AuditContext.summary("内层不该留痕");
            return "ok";
        });
        AuditContext.beginAggregate();

        Object result = aspect.around(joinPoint, action());

        AuditContext.endAggregate();
        assertEquals("ok", result);
        verify(operLogService, never()).record(any(OperLog.class));
        assertNull(AuditContext.peek());
    }

    @Test
    void fallsBackToAnnotationSummary() throws Throwable {
        when(joinPoint.proceed()).thenReturn("ok");

        aspect.around(joinPoint, action());

        assertEquals("调库存（默认摘要）", captured().getSummary());
    }

    @Test
    void defaultsToSystemOperatorWithoutLogin() throws Throwable {
        LoginContext.clear();
        when(joinPoint.proceed()).thenReturn("ok");

        aspect.around(joinPoint, action());

        OperLog saved = captured();
        assertEquals("system", saved.getOperatorName());
        assertEquals("SYSTEM", saved.getRole());
        assertNull(saved.getOperatorId());
    }

    private OperLog captured() {
        ArgumentCaptor<OperLog> captor = ArgumentCaptor.forClass(OperLog.class);
        verify(operLogService).record(captor.capture());
        return captor.getValue();
    }

    private static AuditAction action() throws NoSuchMethodException {
        return Sample.class.getDeclaredMethod("annotated").getAnnotation(AuditAction.class);
    }

    /** 只为拿一份真实注解实例（注解参数与线上打点同构）。 */
    static class Sample {

        @AuditAction(module = OperModules.STOCK, action = "stock.adjust", name = "调库存",
                targetType = "sku", summary = "调库存（默认摘要）")
        public void annotated() {
        }
    }
}
