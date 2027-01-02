-- M93 站内通知中心（买家消息）
--
-- 两条建表决定：
-- 1) 收件人只有注册会员（member_id 指向 ums_member.id）。游客没有稳定收件人，
--    管理端已有工作台待办 / 任务台账 / 操作留痕 / 一致性巡检，不再造管理员收件箱。
-- 2) 不建带 deleted 的唯一键（同 M30/M31/M49 的坑）。消息去重靠「业务状态真的变了才发」，
--    支付回调重放、追加包裹都不走发信路径，因此不需要事件去重表。

CREATE TABLE IF NOT EXISTS `sys_notice`
(
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`  BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID：0 平台自营',
    `member_id`  BIGINT       NOT NULL COMMENT '收件会员：ums_member.id',
    `category`   TINYINT      NOT NULL DEFAULT 1 COMMENT '1 交易 2 售后 3 会员',
    `type`       VARCHAR(32)  NOT NULL COMMENT '事件码：ORDER_PAID / ORDER_SHIPPED / REFUND_WAIT_RETURN / REFUND_DONE / EXCHANGE_RESHIPPED',
    `title`      VARCHAR(64)  NOT NULL COMMENT '标题（≤64，超长按码点截断）',
    `content`    VARCHAR(255) NOT NULL COMMENT '正文（≤255，超长按码点截断）',
    `biz_type`   VARCHAR(16)  DEFAULT NULL COMMENT '关联单据类型：order / refund',
    `biz_id`     BIGINT       DEFAULT NULL COMMENT '关联单据ID',
    `biz_no`     VARCHAR(64)  DEFAULT NULL COMMENT '单号快照，前端点进去用',
    `read_at`    DATETIME     DEFAULT NULL COMMENT '读时间：空即未读',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `deleted`    TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_notice_member` (`tenant_id`, `member_id`, `read_at`, `created_at`),
    KEY `idx_notice_biz` (`tenant_id`, `biz_type`, `biz_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='站内通知：一行一条发给会员的消息';
