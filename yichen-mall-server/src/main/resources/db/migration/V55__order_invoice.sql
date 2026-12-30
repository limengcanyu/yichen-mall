-- M78 订单开票（销项发票申请与开具，v0.75.0）
--
-- 单表：一张订单同时最多一张「有效」申请（status 0 待开票 / 1 已开票），
-- 驳回(2)与撤销(3)都是终态，买家可重新申请新单。
-- 不建带 deleted 的唯一键（同 M30/M31/M49/M74/M75/M76/M77）：
-- 「同订单同时只允许一张有效申请」由 Service 现查保证，逻辑删两次同单会撞键。
--
-- 与 M77（采购发票）没有任何勾稽关系：那一张是「供应商开给我们的票」（进项），
-- 这一张是「我们开给买家的票」（销项）；金额口径也互不引用，不做总账。

CREATE TABLE IF NOT EXISTS `oms_order_invoice`
(
    `id`             BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_id`       BIGINT         NOT NULL COMMENT '订单 ID',
    `order_no`       VARCHAR(32)    NOT NULL COMMENT '订单号快照（台账检索与导出用）',
    `user_id`        BIGINT         NOT NULL COMMENT '下单人（买家侧归属校验）',
    `title_type`     TINYINT        NOT NULL DEFAULT 1 COMMENT '1 个人 / 2 企业',
    `title`          VARCHAR(64)    NOT NULL COMMENT '发票抬头（个人=姓名或「个人」，企业=公司全称）',
    `tax_no`         VARCHAR(32)             DEFAULT NULL COMMENT '税号（企业必填 15~20 位大写字母数字，个人必须为空）',
    `email`          VARCHAR(128)   NOT NULL COMMENT '电子发票接收邮箱',
    `invoice_type`   TINYINT        NOT NULL DEFAULT 1 COMMENT '1 电子普通发票 / 2 增值税专用发票（专票只对企业开放）',
    `amount`         DECIMAL(14, 2) NOT NULL COMMENT '价税合计 = 申请时的实付净额快照（pay_amount − refunded_amount − refunded_freight）',
    `status`         TINYINT        NOT NULL DEFAULT 0 COMMENT '0 待开票 / 1 已开票 / 2 已驳回 / 3 已撤销',
    `invoice_no`     VARCHAR(64)             DEFAULT NULL COMMENT '真实发票号（管理端开票时填写）',
    `invoice_url`    VARCHAR(512)            DEFAULT NULL COMMENT '电子发票 PDF / OFD 链接（可空）',
    `issued_at`      DATE                    DEFAULT NULL COMMENT '开票日期（不许未来）',
    `issued_by`      VARCHAR(32)             DEFAULT NULL COMMENT '开票人',
    `reject_reason`  VARCHAR(100)            DEFAULT NULL COMMENT '驳回原因（2~100 字）',
    `rejected_at`    DATETIME                DEFAULT NULL,
    `rejected_by`    VARCHAR(32)             DEFAULT NULL,
    `canceled_at`    DATETIME                DEFAULT NULL COMMENT '买家撤销时间',
    `remark`         VARCHAR(200)            DEFAULT NULL COMMENT '买家备注',
    `tenant_id`      BIGINT         NOT NULL DEFAULT 0,
    `created_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_order_invoice_order` (`tenant_id`, `order_id`, `status`),
    KEY `idx_order_invoice_status_time` (`tenant_id`, `status`, `created_at`),
    KEY `idx_order_invoice_user` (`tenant_id`, `user_id`, `created_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '订单开票申请（M78，销项发票）';
