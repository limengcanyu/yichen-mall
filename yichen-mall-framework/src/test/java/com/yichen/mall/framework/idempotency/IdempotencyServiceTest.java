package com.yichen.mall.framework.idempotency;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yichen.mall.framework.idempotency.entity.IdempotencyRecord;
import com.yichen.mall.framework.idempotency.mapper.IdempotencyMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 幂等键表操作（M90）：占位成功、四种分流、收尾条件更新、释放。
 *
 * <p>Mapper 全部 mock，考察的是「撞唯一键之后如何分流」这一层判断，不依赖真实数据库。
 */
class IdempotencyServiceTest {

    private IdempotencyMapper mapper;

    private IdempotencyService service;

    private IdempotencyProperties properties;

    private static IdempotencyRequest request(String requestHash) {
        return new IdempotencyRequest("0123456789abcdef", "hash-key", requestHash, "POST", "/api/orders",
                "/api/orders", 0L, 7L, "MEMBER");
    }

    private static IdempotencyRecord existing(String requestHash, int status) {
        IdempotencyRecord row = new IdempotencyRecord();
        row.setId(99L);
        row.setTenantId(0L);
        row.setKeyHash("hash-key");
        row.setRequestHash(requestHash);
        row.setStatus(status);
        row.setHttpStatus(200);
        row.setResponseBody("{\"code\":0,\"data\":{\"id\":11}}");
        row.setTruncated(0);
        return row;
    }

    @BeforeEach
    void setUp() {
        // lambda 列名解析需要 TableInfo（Spring 上下文里由 MP 初始化，单测得手动来一次）
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                IdempotencyRecord.class);
        mapper = mock(IdempotencyMapper.class);
        properties = new IdempotencyProperties();
        service = new IdempotencyService(mapper, properties);
        when(mapper.deleteExpired(any(), any())).thenReturn(0);
    }

    @Test
    void acquiresWhenInsertSucceeds() {
        doAnswer(inv -> {
            IdempotencyRecord row = inv.getArgument(0);
            row.setId(100L);
            return 1;
        }).when(mapper).insert(any(IdempotencyRecord.class));

        IdempotencyAcquire acquire = service.tryAcquire(request("body-hash"));

        assertEquals(IdempotencyAcquire.Result.ACQUIRED, acquire.getResult());
        assertEquals(100L, acquire.getId());
        assertEquals(0L, acquire.getTenantId());

        ArgumentCaptor<IdempotencyRecord> captor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(mapper).insert(captor.capture());
        IdempotencyRecord row = captor.getValue();
        assertEquals(0, row.getStatus(), "占位行必须是「进行中」");
        assertEquals("0123456789abcdef", row.getIdemKey());
        assertEquals("hash-key", row.getKeyHash());
        assertEquals("body-hash", row.getRequestHash());
        assertEquals("MEMBER", row.getRole());
        assertEquals("/api/orders", row.getPath());
        assertNotNull(row.getExpireAt());
        assertTrue(row.getExpireAt().isAfter(LocalDateTime.now().plusHours(23)), "默认 24h 后过期");
    }

    @Test
    void replaysWhenSameKeyAndSameBodyAlreadySucceeded() {
        when(mapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(existing("body-hash", 1));

        IdempotencyAcquire acquire = service.tryAcquire(request("body-hash"));

        assertEquals(IdempotencyAcquire.Result.REPLAY, acquire.getResult());
        assertEquals(200, acquire.getHttpStatus());
        assertEquals("{\"code\":0,\"data\":{\"id\":11}}", acquire.getBody());
        assertFalse(acquire.isTruncated());
    }

    @Test
    void replaysTruncatedWhenResponseWasTooLarge() {
        IdempotencyRecord row = existing("body-hash", 1);
        row.setResponseBody(null);
        row.setTruncated(1);
        when(mapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(row);

        IdempotencyAcquire acquire = service.tryAcquire(request("body-hash"));

        assertEquals(IdempotencyAcquire.Result.REPLAY, acquire.getResult());
        assertTrue(acquire.isTruncated());
        assertEquals(null, acquire.getBody());
    }

    @Test
    void reportsInFlightWhenSameKeyStillRunning() {
        when(mapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(existing("body-hash", 0));

        IdempotencyAcquire acquire = service.tryAcquire(request("body-hash"));

        assertEquals(IdempotencyAcquire.Result.IN_FLIGHT, acquire.getResult());
    }

    @Test
    void reportsKeyReusedWhenSameKeyCarriesDifferentBody() {
        when(mapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(existing("other-body-hash", 1));

        IdempotencyAcquire acquire = service.tryAcquire(request("body-hash"));

        assertEquals(IdempotencyAcquire.Result.KEY_REUSED, acquire.getResult());
    }

    @Test
    void rethrowsWhenDuplicateButRowMissing() {
        when(mapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(null);

        assertThrows(DuplicateKeyException.class, () -> service.tryAcquire(request("body-hash")));
    }

    @Test
    void completeUsesConditionalUpdateOnInFlightRow() {
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertTrue(service.complete(100L, 0L, 200, "{\"code\":0}", false));
    }

    @Test
    void completeReturnsFalseWhenRowAlreadySettled() {
        when(mapper.update(isNull(), any())).thenReturn(0);

        assertFalse(service.complete(100L, 0L, 200, "{\"code\":0}", false));
    }

    @Test
    void releaseDeletesOnlyInFlightRow() {
        when(mapper.deleteInFlight(anyLong())).thenReturn(1);

        assertTrue(service.release(100L, 0L));
        verify(mapper).deleteInFlight(100L);
    }

    @Test
    void releaseDoesNothingWhenRowAlreadySettled() {
        when(mapper.deleteInFlight(anyLong())).thenReturn(0);

        assertFalse(service.release(100L, 0L));
    }

    /** 反向证明：删除必须走物理删的注解方法，不许退回 delete(wrapper)（全局逻辑删会改成 UPDATE）。 */
    @Test
    void releaseNeverUsesLogicalDeleteWrapper() {
        when(mapper.deleteInFlight(anyLong())).thenReturn(1);

        service.release(100L, 0L);

        verify(mapper, never()).delete(any());
    }

    @Test
    void tryAcquireNeverInsertsAfterCompletedRowFound() {
        when(mapper.insert(any(IdempotencyRecord.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(existing("body-hash", 1));

        service.tryAcquire(request("body-hash"));

        verify(mapper, never()).update(isNull(), any());
    }
}
