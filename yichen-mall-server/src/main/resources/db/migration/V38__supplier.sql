-- M57：供应商主数据与补货单挂供应商
--
-- 一张新表 pms_supplier（供应商主数据，只启停不删除）+ 两处加列：
--   pms_sku.supplier_id            主供应商（可空，一个 SKU 一个）
--   pms_replenish_order.supplier_* 下单时的供应商快照（改名不回刷历史单）
--
-- 不建「带 deleted 的唯一键」（同 M30/M31/M49/M51/M54/M55 的坑）：
-- 供应商编码与名称的同店唯一性由 SupplierService 现查保证。
CREATE TABLE IF NOT EXISTS `pms_supplier`
(
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code`       VARCHAR(32)  DEFAULT NULL COMMENT '供应商编码：手填或 SUP{id:04d} 自动生成',
    `name`       VARCHAR(64)  NOT NULL COMMENT '供应商名称，同店唯一',
    `contact`    VARCHAR(32)  DEFAULT NULL COMMENT '联系人',
    `phone`      VARCHAR(32)  DEFAULT NULL COMMENT '电话',
    `address`    VARCHAR(256) DEFAULT NULL COMMENT '地址',
    `status`     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    `remark`     VARCHAR(200) DEFAULT NULL COMMENT '备注',
    `tenant_id`  BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`    TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_supplier_code` (`tenant_id`, `code`),
    KEY `idx_supplier_name` (`tenant_id`, `name`),
    KEY `idx_supplier_status` (`tenant_id`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '供应商主数据';

-- 演示供应商：编码显式给，便于演示数据与文档引用；重复执行幂等
INSERT INTO `pms_supplier` (`code`, `name`, `contact`, `phone`, `address`, `status`, `remark`, `tenant_id`)
SELECT 'SUP0001', '华东数码供应链', '陈立', '021-55660011', '上海市徐汇区漕溪北路 88 号', 1, '演示供应商：手机与数码配件', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_supplier` WHERE `code` = 'SUP0001' AND `deleted` = 0);

INSERT INTO `pms_supplier` (`code`, `name`, `contact`, `phone`, `address`, `status`, `remark`, `tenant_id`)
SELECT 'SUP0002', '深圳优选电子', '林嘉明', '0755-83221199', '深圳市福田区华强北路 200 号', 1, '演示供应商：耳机与智能穿戴', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_supplier` WHERE `code` = 'SUP0002' AND `deleted` = 0);

INSERT INTO `pms_supplier` (`code`, `name`, `contact`, `phone`, `address`, `status`, `remark`, `tenant_id`)
SELECT 'SUP0003', '云栖自营仓', '周晓', '0571-88223344', '杭州市余杭区文一西路 969 号', 1, '演示供应商：自营仓直发', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_supplier` WHERE `code` = 'SUP0003' AND `deleted` = 0);

-- SKU 主供应商：可空，历史数据不回填（演示数据在 scripts/demo_data.sql 里分配）
ALTER TABLE `pms_sku`
    ADD COLUMN `supplier_id` BIGINT DEFAULT NULL COMMENT '主供应商ID（pms_supplier.id，可空）' AFTER `sku_no`,
    ADD KEY `idx_sku_supplier` (`tenant_id`, `supplier_id`);

-- 补货单的供应商快照（未指定供应商时为空）
ALTER TABLE `pms_replenish_order`
    ADD COLUMN `supplier_id`   BIGINT      DEFAULT NULL COMMENT '供应商ID（可空）' AFTER `replenish_no`,
    ADD COLUMN `supplier_name` VARCHAR(64) DEFAULT NULL COMMENT '供应商名称快照' AFTER `supplier_id`,
    ADD KEY `idx_replenish_order_supplier` (`tenant_id`, `supplier_id`);
