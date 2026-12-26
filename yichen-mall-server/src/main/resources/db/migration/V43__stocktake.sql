-- M62：库存盘点单（账面 vs 实盘 · 差异审核 · 盘点调整）
--
-- 现状：库存只有两条写入口（批量调库存 CSV = SET/DELTA 人工调整、采购入库），
-- 都是「已知目标数直接改」，没有「点数 → 账面快照 → 差异审核 → 调整」的单据层，
-- 老板问「这个月盘亏多少」只能翻 pms_stock_log type=4 一条条加。
--
-- 口径：
--   1) 账面是快照：明细 book_qty 在生成盘点单时写定，之后 pms_sku.stock 怎么变都不回刷；
--   2) 确认按「差异量」做 DELTA 调整（counted - book），不是 SET 到实盘——
--      快照到确认之间可能有正常出库/入库，SET 会把这段时间的真实变动吞掉；
--   3) 明细不落 diff_qty 列，一律 counted_qty - book_qty 现算（落列就有第二套真相）；
--   4) 单头不落 gain_qty/loss_qty，同理现算；
--   5) 单号只建普通索引，不建带 deleted 的唯一键（同 M30/M49/M57/M59 的坑），
--      唯一性由 StocktakeService 现查顺延；
--   6) 盘点单本身不改库存，只有「确认」才写 pms_sku.stock 与 pms_stock_log(type=9)。

CREATE TABLE `pms_stocktake`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `stocktake_no`  VARCHAR(32)  NOT NULL COMMENT '盘点单号：PC+yyyyMMdd+6 位当日序号',
    `name`          VARCHAR(64)  NOT NULL COMMENT '盘点名称（如「12 月全仓盘点」）',
    `scope`         TINYINT      NOT NULL DEFAULT 1 COMMENT '盘点范围：1 全量 2 按分类 3 手工选',
    `scope_ref`     VARCHAR(255) DEFAULT NULL COMMENT '范围摘要（展示用，不参与计算）',
    `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 盘点中 2 待审核 3 已完成 4 已取消',
    `item_count`    INT          NOT NULL DEFAULT 0 COMMENT '明细行数（生成时写定）',
    `counted_count` INT          NOT NULL DEFAULT 0 COMMENT '已填实盘行数（保存实盘时刷新）',
    `created_by`    VARCHAR(64)  DEFAULT NULL COMMENT '建单人',
    `submitted_by`  VARCHAR(64)  DEFAULT NULL COMMENT '提交人',
    `canceled_by`   VARCHAR(64)  DEFAULT NULL COMMENT '取消人',
    `started_at`    DATETIME     DEFAULT NULL COMMENT '生成（开始盘点）时间',
    `submitted_at`  DATETIME     DEFAULT NULL COMMENT '提交待审核时间',
    `finished_at`   DATETIME     DEFAULT NULL COMMENT '确认调整（完成）时间',
    `canceled_at`   DATETIME     DEFAULT NULL COMMENT '取消时间',
    `remark`        VARCHAR(255) DEFAULT NULL COMMENT '备注',
    `tenant_id`     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_stocktake_no` (`stocktake_no`),
    KEY `idx_stocktake_status` (`tenant_id`, `status`, `id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='库存盘点单（M62）';

CREATE TABLE `pms_stocktake_item`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `stocktake_id` BIGINT      NOT NULL COMMENT '盘点单 ID',
    `sku_id`      BIGINT       NOT NULL COMMENT 'SKU ID',
    `sku_no`      VARCHAR(32)  DEFAULT NULL COMMENT 'SKU 编码快照',
    `sku_name`    VARCHAR(128) NOT NULL COMMENT 'SKU 名称快照',
    `spu_name`    VARCHAR(128) DEFAULT NULL COMMENT '商品名称快照',
    `book_qty`    INT          NOT NULL DEFAULT 0 COMMENT '账面快照 = 生成时的 pms_sku.stock（不含锁定）',
    `counted_qty` INT          DEFAULT NULL COMMENT '实盘件数（NULL=未盘）',
    `reason`      VARCHAR(100) DEFAULT NULL COMMENT '差异原因',
    `tenant_id`   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_stocktake_item` (`stocktake_id`, `id`),
    KEY `idx_stocktake_item_sku` (`sku_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='库存盘点明细（M62）';
