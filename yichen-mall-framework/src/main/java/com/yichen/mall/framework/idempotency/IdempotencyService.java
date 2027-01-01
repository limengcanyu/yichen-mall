package com.yichen.mall.framework.idempotency;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yichen.mall.framework.idempotency.entity.IdempotencyRecord;
import com.yichen.mall.framework.idempotency.mapper.IdempotencyMapper;
import com.yichen.mall.framework.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 幂等键的表操作唯一实现（M90）：占位 / 完成 / 释放。
 *
 * <p>并发正确性只靠唯一键 {@code (tenant_id, key_hash)}：插入成功者拿到占位，其余按「已完成回放 / 处理中 409 /
 * 键复用 409」分流。这里**不加锁、不 sleep 等待**——客户端自己重试即可。
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private static final int STATUS_IN_FLIGHT = 0;

    private static final int STATUS_DONE = 1;

    private final IdempotencyMapper idempotencyMapper;

    private final IdempotencyProperties properties;

    public IdempotencyService(IdempotencyMapper idempotencyMapper, IdempotencyProperties properties) {
        this.idempotencyMapper = idempotencyMapper;
        this.properties = properties;
    }

    /**
     * 尝试占用一个键。
     *
     * <p>先物理删掉同键的过期行（否则过期键永远抢不到），再插入。插入撞唯一键说明键已存在，
     * 按请求体哈希与状态分流。
     */
    public IdempotencyAcquire tryAcquire(IdempotencyRequest req) {
        LocalDateTime now = LocalDateTime.now();
        // 物理删，不能用 delete(wrapper)：全局逻辑删会改成 UPDATE deleted = 1（见 Mapper 注释）
        idempotencyMapper.deleteExpired(req.keyHash(), now);

        IdempotencyRecord row = new IdempotencyRecord();
        row.setTenantId(req.tenantId());
        row.setKeyHash(req.keyHash());
        row.setIdemKey(req.idemKey());
        row.setUserId(req.userId());
        row.setRole(req.role());
        row.setMethod(req.method());
        row.setPath(req.path());
        row.setRequestHash(req.requestHash());
        row.setStatus(STATUS_IN_FLIGHT);
        row.setTruncated(0);
        row.setExpireAt(now.plusHours(Math.max(1L, properties.getTtlHours())));
        log.debug("幂等键占位 key={} hash={}", req.idemKey(), req.keyHash().substring(0, 8));
        try {
            idempotencyMapper.insert(row);
            log.debug("幂等键占位成功 id={}", row.getId());
            return IdempotencyAcquire.acquired(row.getId(), req.tenantId());
        } catch (RuntimeException e) {
            // 不按异常类型判冲突：MyBatis 包一层之后异常类可能被换掉（首跑就踩到）。
            // 回查到行才算「键已存在」，查不到说明是真故障，抛给上层 fail-open。
            IdempotencyRecord exist = findOne(req.keyHash());
            if (exist == null) {
                throw e;
            }
            if (!Objects.equals(exist.getRequestHash(), req.requestHash())) {
                return IdempotencyAcquire.keyReused();
            }
            if (Objects.equals(exist.getStatus(), STATUS_DONE)) {
                return IdempotencyAcquire.replay(req.tenantId(), exist.getHttpStatus(), exist.getResponseBody(),
                        Objects.equals(exist.getTruncated(), 1));
            }
            return IdempotencyAcquire.inFlight();
        }
    }

    /**
     * 首次请求成功收尾：写回放体并把状态置「已完成」。
     *
     * <p>条件更新 {@code WHERE status = 0}，0 行说明别人已抢先完成，只 warn。
     * 收尾发生在 Filter 阶段，此时 {@code TenantContext} 可能已被拦截器清理，故显式带上租户。
     */
    public boolean complete(long id, long tenantId, int httpStatus, String body, boolean truncated) {
        return TenantContext.call(tenantId, () -> {
            int updated = idempotencyMapper.update(null, Wrappers.<IdempotencyRecord>lambdaUpdate()
                    .set(IdempotencyRecord::getStatus, STATUS_DONE)
                    .set(IdempotencyRecord::getHttpStatus, httpStatus)
                    .set(IdempotencyRecord::getResponseBody, truncated ? null : body)
                    .set(IdempotencyRecord::getTruncated, truncated ? 1 : 0)
                    .eq(IdempotencyRecord::getId, id)
                    .eq(IdempotencyRecord::getStatus, STATUS_IN_FLIGHT));
            if (updated == 0) {
                log.warn("幂等键收尾未命中进行中记录 id={}（可能已被并发完成）", id);
            }
            return updated > 0;
        });
    }

    /**
     * 释放占位：本次是业务失败或异常，物理删掉占位行，让同键可以重试。
     *
     * <p>用条件删 {@code status = 0}，误删已完成的行是不可能的（那会毁掉回放）。
     */
    public boolean release(long id, long tenantId) {
        return TenantContext.call(tenantId, () -> idempotencyMapper.deleteInFlight(id) > 0);
    }

    private IdempotencyRecord findOne(String keyHash) {
        return idempotencyMapper.selectOne(Wrappers.<IdempotencyRecord>lambdaQuery()
                .eq(IdempotencyRecord::getKeyHash, keyHash)
                .last("limit 1"));
    }
}
