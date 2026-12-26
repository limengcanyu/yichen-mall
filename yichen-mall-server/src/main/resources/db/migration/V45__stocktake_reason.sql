-- M64：盘点差异归因（原因字典 + 逐行归类）
--
-- 现状：M63 已经能看出「谁总在少」（趋势 / 排行 / SKU 历史），但答不出「为什么少」。
-- 明细上的 reason 是一行 100 字自由文本，聚合不了；而差异在「确认」那一刻已按 DELTA 入账，
-- 归因是事后调查，永远不该再动数量与流水。
--
-- 口径：
--   1) 归因只写 pms_stocktake_item.reason_code 一列，不碰 book_qty / counted_qty、
--      不动 pms_sku.stock、不写 pms_stock_log、不改单据状态（归因 ≠ 流程，没有状态机）；
--   2) reason 保留为自由备注，reason_code 是归类键，两者都可为空，不做强制配对；
--   3) 字典只启停不删除（删行会让历史统计出现空洞），因此不需要带 deleted 的唯一键，
--      code 的唯一性由 StocktakeReasonService 现查（同 M30/M43/M49/M57/M59 的坑）；
--   4) 明细只存 code、不落名称快照（与 M28 售后原因相反）：归因是统计口径，字典改名要
--      立刻反映到历史统计，否则同一口径会拆成两行；
--   5) 历史行不回填 reason_code（NULL 就是「未归因」，不造假数据）。

CREATE TABLE `pms_stocktake_reason`
(
    `id`         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code`       VARCHAR(32) NOT NULL COMMENT '原因编码：大写字母/数字/下划线，创建后不可改',
    `name`       VARCHAR(32) NOT NULL COMMENT '原因名称（可改，改名即时反映到历史统计）',
    `direction`  TINYINT     NOT NULL DEFAULT 3 COMMENT '适用方向：1 盘盈 2 盘亏 3 两者通用',
    `sort_no`    INT         NOT NULL DEFAULT 10 COMMENT '排序，越小越前（0~9999）',
    `enabled`    TINYINT     NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用（不删除）',
    `remark`     VARCHAR(255) DEFAULT NULL COMMENT '备注',
    `tenant_id`  BIGINT      NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`    TINYINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_stocktake_reason_enabled` (`tenant_id`, `enabled`, `sort_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='盘点差异原因字典（M64）';

ALTER TABLE `pms_stocktake_item`
    ADD COLUMN `reason_code` VARCHAR(32) DEFAULT NULL COMMENT '差异原因编码（M64，NULL=未归因）' AFTER `reason`,
    ADD KEY `idx_stocktake_item_reason` (`tenant_id`, `reason_code`);

-- 平台自营的字典种子：按 code 判存在，重复执行不会叠加（子店由 TenantBootstrapService 播种）
INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'PICK_ERROR', '拣货错发', 2, 10, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'PICK_ERROR' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'LOST', '丢失/短少', 2, 20, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'LOST' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'DAMAGED', '破损报废', 2, 30, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'DAMAGED' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'INBOUND_MISS', '入库漏记', 2, 40, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'INBOUND_MISS' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'RETURN_MISS', '退货未入账', 1, 50, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'RETURN_MISS' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'MISPLACED', '货位串货', 2, 60, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'MISPLACED' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'COUNT_ERROR', '盘错更正', 3, 70, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'COUNT_ERROR' AND `deleted` = 0);

INSERT INTO `pms_stocktake_reason` (`tenant_id`, `code`, `name`, `direction`, `sort_no`, `enabled`)
SELECT 0, 'OTHER', '其他', 3, 999, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_stocktake_reason` WHERE `tenant_id` = 0 AND `code` = 'OTHER' AND `deleted` = 0);
