-- M58：到货质检与让步接收
--
-- M56 的到货登记默认「到货即合格」。现实收货要检验，结果分三类：合格 / 让步接收 / 拒收。
-- 本迁移把检验结论带进到货链路，只加列、不建表：
--   pms_replenish_rule.inspect_required   这个 SKU 到货是否必须填检验结论（默认 0 免检）
--   pms_replenish_receipt_item            本次登记的合格 / 让步 / 拒收三个数（和 = arrived_qty）
--   pms_replenish_order_item.received_qty 累计真入库件数（= 合格 + 让步）
--   pms_replenish_order_item.rejected_qty 累计拒收件数（不入库）
--   pms_replenish_order.received_qty / rejected_qty  单头汇总（Σ 明细）
--
-- 口径：arrived_qty 仍是「实到含拒收」，恒满足 arrived_qty = received_qty + rejected_qty；
-- 库存只加 received_qty，拒收件数只留痕（不写 pms_stock_log、不动 pms_sku.stock）。
--
-- 历史回填：M56 期间的到货件数当时确实全额入库，一律视为「全部合格」。

ALTER TABLE `pms_replenish_rule`
    ADD COLUMN `inspect_required` TINYINT NOT NULL DEFAULT 0 COMMENT '到货是否需质检：1 需检 0 免检' AFTER `enabled`;

ALTER TABLE `pms_replenish_receipt_item`
    ADD COLUMN `qualified_qty` INT NOT NULL DEFAULT 0 COMMENT '本次合格件数' AFTER `arrived_qty`,
    ADD COLUMN `conceded_qty`  INT NOT NULL DEFAULT 0 COMMENT '本次让步接收件数' AFTER `qualified_qty`,
    ADD COLUMN `rejected_qty`  INT NOT NULL DEFAULT 0 COMMENT '本次拒收件数（不入库）' AFTER `conceded_qty`;

ALTER TABLE `pms_replenish_order_item`
    ADD COLUMN `received_qty` INT NOT NULL DEFAULT 0 COMMENT '累计入库件数（合格+让步）' AFTER `arrived_qty`,
    ADD COLUMN `rejected_qty` INT NOT NULL DEFAULT 0 COMMENT '累计拒收件数（不入库）' AFTER `received_qty`;

ALTER TABLE `pms_replenish_order`
    ADD COLUMN `received_qty` INT NOT NULL DEFAULT 0 COMMENT '累计入库件数（Σ 明细）' AFTER `arrived_qty`,
    ADD COLUMN `rejected_qty` INT NOT NULL DEFAULT 0 COMMENT '累计拒收件数（Σ 明细）' AFTER `received_qty`;

UPDATE `pms_replenish_receipt_item`
SET `qualified_qty` = `arrived_qty`
WHERE `arrived_qty` > 0
  AND `qualified_qty` = 0;

UPDATE `pms_replenish_order_item`
SET `received_qty` = `arrived_qty`
WHERE `arrived_qty` > 0
  AND `received_qty` = 0;

UPDATE `pms_replenish_order`
SET `received_qty` = `arrived_qty`
WHERE `arrived_qty` > 0
  AND `received_qty` = 0;
