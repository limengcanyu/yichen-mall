-- M59：采购退货（拒收件退供应商）
--
-- M58 把到货拆成「合格 / 让步 / 拒收」，拒收只落两个计数、没有单据：
--   对不上供应商（谈「退了 10 件」时没有单号可引用）、
--   会被重复退（只有「拒了多少」没有「退了多少」）、
--   运营查不出按供应商的退货情况。
-- 本迁移建退货单主子表，并给到货明细加「累计已退」作为额度锚点。
--
-- 口径：
--   可退 = rejected_qty - returned_qty，锚在「到货明细行」而不是补货明细行——
--   同一补货明细可能分多次到货，每批拒收是不同货，凭证要能追到那一批。
--   拒收件从未入库，退货只走单据流：不动 pms_sku.stock、不写 pms_stock_log
--   （写一条出库流水会把库存写成负数）。
--   单号 return_no 只建普通索引，不建带 deleted 的唯一键（同 M30/M49 的坑），
--   唯一性由 PurchaseReturnService 现查。

CREATE TABLE `pms_purchase_return`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `return_no`     VARCHAR(32)  NOT NULL COMMENT '退货单号：PT+yyyyMMdd+6 位当日序号',
    `order_id`      BIGINT       NOT NULL COMMENT '来源补货单 ID',
    `replenish_no`  VARCHAR(32)  DEFAULT NULL COMMENT '补货单号快照',
    `supplier_id`   BIGINT       DEFAULT NULL COMMENT '供应商 ID 快照（补货单上没指定时为空）',
    `supplier_name` VARCHAR(64)  DEFAULT NULL COMMENT '供应商名称快照',
    `status`        TINYINT      NOT NULL DEFAULT 0 COMMENT '0 待退货 1 已退货 2 已取消',
    `total_qty`     INT          NOT NULL DEFAULT 0 COMMENT '退货总件数（Σ 明细 return_qty）',
    `reason`        VARCHAR(100) NOT NULL COMMENT '退货原因（自由文本）',
    `remark`        VARCHAR(255) DEFAULT NULL COMMENT '备注',
    `created_by`    VARCHAR(64)  DEFAULT NULL COMMENT '建单人',
    `finished_by`   VARCHAR(64)  DEFAULT NULL COMMENT '确认已退的操作人',
    `finished_at`   DATETIME     DEFAULT NULL COMMENT '确认已退时间',
    `canceled_by`   VARCHAR(64)  DEFAULT NULL COMMENT '取消人',
    `canceled_at`   DATETIME     DEFAULT NULL COMMENT '取消时间',
    `tenant_id`     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_return_no` (`return_no`),
    KEY `idx_status_created` (`status`, `created_at`),
    KEY `idx_order` (`order_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='采购退货单（M59）';

CREATE TABLE `pms_purchase_return_item`
(
    `id`              BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `return_id`       BIGINT      NOT NULL COMMENT '退货单 ID',
    `receipt_item_id` BIGINT      NOT NULL COMMENT '来源到货明细行 ID（可退额度锚点）',
    `receipt_id`      BIGINT      DEFAULT NULL COMMENT '来源到货单 ID',
    `receipt_no`      VARCHAR(32) DEFAULT NULL COMMENT '来源到货单号快照',
    `order_item_id`   BIGINT      DEFAULT NULL COMMENT '来源补货明细行 ID',
    `sku_id`          BIGINT      DEFAULT NULL COMMENT 'SKU ID',
    `sku_no`          VARCHAR(32) DEFAULT NULL COMMENT 'SKU 编码快照',
    `sku_name`        VARCHAR(64) DEFAULT NULL COMMENT 'SKU 名称快照',
    `rejected_qty`    INT         NOT NULL DEFAULT 0 COMMENT '该到货行拒收总数快照',
    `return_qty`      INT         NOT NULL COMMENT '本次退货件数',
    `tenant_id`       BIGINT      NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    `created_at`      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         TINYINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_return` (`return_id`),
    KEY `idx_receipt_item` (`receipt_item_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='采购退货明细（M59）';

ALTER TABLE `pms_replenish_receipt_item`
    ADD COLUMN `returned_qty` INT NOT NULL DEFAULT 0 COMMENT '累计已退件数（M59，生成 +N / 取消 -N）'
        AFTER `rejected_qty`;
