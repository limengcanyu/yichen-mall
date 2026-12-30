-- M82 采购红字发票（v0.79.0）
--
-- 进项侧的红冲落点：M77 只给了「整票作废」（status 1→2），开错金额只能作废重登，
-- 且作废前「已开票」永远按票面算 —— 票被冲掉一部分，可付上限（M79）与
-- 可开票额度（M77）都还挂着原来那个数。
--
-- 关键设计（见 docs/设计_M82-采购红字发票.md §2.1）：
--   * 逐行红冲，不按比例摊分 —— 额度锚在到货单维度，摊分会产生第二套口径；
--   * 行级 red_amount 是「额度占用的唯一计数列」（同 M59 的 returned_qty），
--     红冲单两表只做审计；
--   * 红冲不改票头 amount / tax_amount / total_amount / status，净额全部派生。
--
-- 不建带 deleted 的唯一键（同 M30/M31/M49/M54/M74/M75/M76/M81）：
-- 「同供应商红字票号唯一」由 Service 现查。

ALTER TABLE `pms_purchase_invoice_item`
    ADD COLUMN `red_amount` DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '累计已红冲额（不含税，额度占用唯一计数列）' AFTER `invoice_amount`;

CREATE TABLE IF NOT EXISTS `pms_purchase_invoice_red`
(
    `id`             BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `red_no`         VARCHAR(16)    NOT NULL COMMENT '红冲单号 PH+yyyyMMdd+6 位',
    `invoice_id`     BIGINT         NOT NULL COMMENT '被冲的蓝字发票 ID',
    `invoice_no`     VARCHAR(32)    NOT NULL COMMENT '蓝字发票号快照（票改名不回刷）',
    `supplier_id`    BIGINT                  DEFAULT NULL COMMENT '供应商 ID 快照，可空=未指定',
    `supplier_name`  VARCHAR(64)             DEFAULT NULL COMMENT '供应商名称快照',
    `red_invoice_no` VARCHAR(64)    NOT NULL COMMENT '红字发票号（手填，同供应商内不重复）',
    `red_date`       DATE           NOT NULL COMMENT '红冲日期（不晚于今天、不早于原票开票日）',
    `amount`         DECIMAL(14, 2) NOT NULL COMMENT '红冲不含税金额 = Σ 明细（服务端按行重算）',
    `tax_rate`       DECIMAL(5, 2)  NOT NULL DEFAULT 0.00 COMMENT '税率快照（取自蓝字票）',
    `tax_amount`     DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '红冲税额 = 金额 × 税率 / 100（2 位 HALF_UP）',
    `item_count`     INT            NOT NULL DEFAULT 0 COMMENT '覆盖的到货单行数',
    `reason`         VARCHAR(100)   NOT NULL COMMENT '红冲原因（2~100 字）',
    `created_by`     VARCHAR(32)             DEFAULT NULL COMMENT '登记人',
    `created_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `remark`         VARCHAR(255)            DEFAULT NULL,
    `tenant_id`      BIGINT         NOT NULL DEFAULT 0,
    `deleted`        TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_red_no` (`red_no`),
    KEY `idx_red_invoice` (`tenant_id`, `invoice_id`, `red_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '采购红字发票（M82）';

CREATE TABLE IF NOT EXISTS `pms_purchase_invoice_red_item`
(
    `id`              BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `red_id`          BIGINT         NOT NULL COMMENT '所属红冲单',
    `invoice_item_id` BIGINT         NOT NULL COMMENT '蓝字发票明细行 ID（额度锚点）',
    `receipt_id`      BIGINT         NOT NULL COMMENT '到货单 ID（冗余，便于按单统计）',
    `receipt_no`      VARCHAR(32)    NOT NULL COMMENT '到货单号快照',
    `amount`          DECIMAL(14, 2) NOT NULL COMMENT '本行红冲额（不含税，> 0）',
    `sort_no`         INT            NOT NULL DEFAULT 0 COMMENT '行序（入参顺序，1 起）',
    `tenant_id`       BIGINT         NOT NULL DEFAULT 0,
    `deleted`         TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_red_item_red` (`red_id`, `sort_no`),
    KEY `idx_red_item_inv_item` (`tenant_id`, `invoice_item_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '采购红字发票明细（M82，一行 = 一条蓝字明细的本次红冲额）';
