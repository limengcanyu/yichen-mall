-- M89：管理端操作审计留痕（谁在哪个店改了什么）
-- 单表；tenant_id 由租户插件自动追加条件；不建带 deleted 的唯一键（同 M44/M49/M62 的坑）
CREATE TABLE `sys_oper_log` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT,
    `tenant_id`     BIGINT        NOT NULL DEFAULT 0,
    `module`        VARCHAR(32)   NOT NULL COMMENT '模块码：goods/stock/refund/finance/marketing/shop/job',
    `action`        VARCHAR(64)   NOT NULL COMMENT '动作码：sku.cost-price / stock.adjust / refund.approve …',
    `action_name`   VARCHAR(64)   NOT NULL COMMENT '动作中文名快照（改名不改历史行）',
    `operator_id`   BIGINT        NULL     COMMENT '操作人 id；无请求上下文时为空',
    `operator_name` VARCHAR(64)   NOT NULL COMMENT '操作人账号快照；无上下文写 system',
    `role`          VARCHAR(16)   NOT NULL COMMENT 'ADMIN / SYSTEM',
    `target_type`   VARCHAR(32)   NULL     COMMENT '对象类型：sku/refund/stocktake/tenant/coupon/account/job',
    `target_id`     BIGINT        NULL,
    `target_no`     VARCHAR(64)   NULL     COMMENT '人类可读单号：SP001-0001 / RF… / 盘点单号',
    `summary`       VARCHAR(255)  NOT NULL COMMENT '中文一句话：把「SP001-0001」成本价从 12.00 改成 15.00',
    `detail`        VARCHAR(1000) NULL     COMMENT '补充明细（KV 串，敏感值已打码）',
    `request_uri`   VARCHAR(255)  NULL,
    `http_method`   VARCHAR(8)    NULL,
    `status`        TINYINT       NOT NULL DEFAULT 1 COMMENT '1 成功 / 0 失败',
    `error_msg`     VARCHAR(255)  NULL     COMMENT '失败原因：异常类简名: message（截 255）',
    `cost_ms`       INT           NULL     COMMENT '本次调用耗时（毫秒）',
    `created_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_oper_log_created` (`tenant_id`, `created_at`),
    KEY `idx_oper_log_action` (`tenant_id`, `action`, `created_at`),
    KEY `idx_oper_log_target` (`tenant_id`, `target_type`, `target_id`),
    KEY `idx_oper_log_operator` (`tenant_id`, `operator_id`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='管理端操作审计';
