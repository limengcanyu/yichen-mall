-- M19 订单发货物流：商家发货时登记承运商与运单号（历史订单保持空值）

ALTER TABLE oms_order
    ADD COLUMN ship_company VARCHAR(32) NULL COMMENT '承运商（发货时登记）' AFTER ship_time,
    ADD COLUMN ship_no      VARCHAR(64) NULL COMMENT '运单号（发货时登记）' AFTER ship_company;
