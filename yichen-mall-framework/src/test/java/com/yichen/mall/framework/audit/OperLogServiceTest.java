package com.yichen.mall.framework.audit;

import com.yichen.mall.framework.audit.entity.OperLog;
import com.yichen.mall.framework.audit.mapper.OperLogMapper;
import com.yichen.mall.framework.audit.service.OperLogService;
import com.yichen.mall.framework.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审计落库语义（M89）：脱敏、截断、租户与状态兜底、写失败不冒泡。
 *
 * <p>重点锁两条容易被改坏的口径：<b>敏感值必须打码</b>（否则审计表本身成了小抄），
 * 以及 <b>审计失败不能拖业务</b>（insert 抛异常也只 warn）。
 */
class OperLogServiceTest {

    private OperLogMapper operLogMapper;
    private OperLogService operLogService;

    @BeforeEach
    void setUp() {
        operLogMapper = mock(OperLogMapper.class);
        operLogService = new OperLogService(operLogMapper, true);
        TenantContext.setTenantId(7L);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void maskHidesSensitiveValues() {
        assertEquals("password=***", OperLogService.mask("password=123456"));
        assertEquals("adminPwd=***; operator=admin", OperLogService.mask("adminPwd=xyz; operator=admin"));
        assertEquals("Token=***", OperLogService.mask("Token=abc"));
        assertNull(OperLogService.mask("   "));
        assertNull(OperLogService.mask(null));
    }

    @Test
    void maskKeepsNonSensitiveValues() {
        assertEquals("costBefore=12.00; costAfter=15.00",
                OperLogService.mask("costBefore=12.00; costAfter=15.00"));
        // 没有 key 的裸文本原样保留（不做猜测式打码）
        assertEquals("备注里有条分号; costAfter=15.00", OperLogService.mask("备注里有条分号; costAfter=15.00"));
    }

    @Test
    void recordFillsTenantAndDefaultsStatus() {
        OperLog row = new OperLog();
        row.setModule(OperModules.STOCK);
        row.setAction("stock.adjust");
        row.setActionName("调库存");
        row.setOperatorName("admin");
        row.setRole("ADMIN");
        row.setCreatedAt(null);

        operLogService.record(row);

        ArgumentCaptor<OperLog> captor = ArgumentCaptor.forClass(OperLog.class);
        verify(operLogMapper).insert(captor.capture());
        OperLog saved = captor.getValue();
        assertEquals(7L, saved.getTenantId());
        assertEquals(1, saved.getStatus());
        assertEquals("stock.adjust", saved.getAction());
    }

    @Test
    void recordTruncatesLongText() {
        OperLog row = new OperLog();
        row.setAction("stock.adjust");
        row.setSummary("字".repeat(300));
        row.setDetail("k=" + "v".repeat(1200));
        row.setErrorMsg("e".repeat(400));
        row.setTargetNo("t".repeat(100));

        operLogService.record(row);

        assertEquals(255, row.getSummary().length());
        assertTrue(row.getSummary().endsWith("…"));
        assertEquals(1000, row.getDetail().length());
        assertEquals(255, row.getErrorMsg().length());
        assertEquals(64, row.getTargetNo().length());
    }

    @Test
    void recordSwallowsMapperFailure() {
        when(operLogMapper.insert(any(OperLog.class))).thenThrow(new IllegalStateException("db down"));
        OperLog row = new OperLog();
        row.setAction("stock.adjust");

        assertDoesNotThrow(() -> operLogService.record(row));
        verify(operLogMapper).insert(any(OperLog.class));
    }

    @Test
    void disabledAuditSkipsInsert() {
        OperLogService disabled = new OperLogService(operLogMapper, false);

        disabled.record(new OperLog());

        verify(operLogMapper, never()).insert(any(OperLog.class));
    }
}
