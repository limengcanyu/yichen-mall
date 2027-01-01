-- M90：写接口幂等键（Idempotency-Key）
-- 单表；tenant_id 由租户插件追加条件。
-- 唯一键 (tenant_id, key_hash) 是并发正确性的唯一保障：本表**不做逻辑删除**
-- （过期行由「同键重新占用」时物理 DELETE），因此不存在「逻辑删两次撞键」的问题。
CREATE TABLE `sys_idempotency` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT,
    `tenant_id`     BIGINT        NOT NULL DEFAULT 0,
    `key_hash`      CHAR(64)      NOT NULL COMMENT 'SHA-256(tenant|userId|归一化路径|客户端键)',
    `idem_key`      VARCHAR(64)   NOT NULL COMMENT '客户端原始键（排障与证据保留）',
    `user_id`       BIGINT        NOT NULL COMMENT '会员 / 游客 / 管理员 id',
    `role`          VARCHAR(16)   NOT NULL COMMENT 'ADMIN / MEMBER / GUEST 快照',
    `method`        VARCHAR(8)    NOT NULL,
    `path`          VARCHAR(255)  NOT NULL COMMENT '归一化路径（数字段换成 *）',
    `request_hash`  CHAR(64)      NOT NULL COMMENT 'SHA-256(方法|完整路径|请求体)，识别键复用',
    `status`        TINYINT       NOT NULL DEFAULT 0 COMMENT '0 进行中 / 1 已完成',
    `http_status`   INT           NULL     COMMENT '首次响应的 HTTP 状态（回放用）',
    `response_body` MEDIUMTEXT    NULL     COMMENT '首次响应体；≤32KB 才存，超出置空并标 truncated',
    `truncated`     TINYINT       NOT NULL DEFAULT 0 COMMENT '1 响应过大未缓存',
    `expire_at`     DATETIME      NOT NULL COMMENT '过期时间（默认 24h），过期后同键可重新占用',
    `created_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_idem_key_hash` (`tenant_id`, `key_hash`),
    KEY `idx_idem_expire` (`tenant_id`, `expire_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='写接口幂等键';
