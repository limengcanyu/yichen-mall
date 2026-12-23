-- M44：商品与规格业务编码（同店唯一）。
-- 编码派生自自增 id，天然唯一；手填编码禁止占用自动号段（SP+6 位 / spu_no-4 位），
-- 因此不建唯一索引（业务惯例：不建带 deleted 的唯一键），唯一性由 SpuNoService 校验。

ALTER TABLE pms_spu ADD COLUMN spu_no VARCHAR(32) NULL COMMENT '商品编码，同店唯一' AFTER id;
ALTER TABLE pms_sku ADD COLUMN sku_no VARCHAR(48) NULL COMMENT '规格编码，同店唯一' AFTER id;

UPDATE pms_spu SET spu_no = CONCAT('SP', LPAD(id, 6, '0')) WHERE spu_no IS NULL OR spu_no = '';
UPDATE pms_sku s
    JOIN pms_spu p ON p.id = s.spu_id
   SET s.sku_no = CONCAT(p.spu_no, '-', LPAD(s.id, 4, '0'))
 WHERE s.sku_no IS NULL OR s.sku_no = '';

CREATE INDEX idx_spu_no ON pms_spu (tenant_id, spu_no);
CREATE INDEX idx_sku_no ON pms_sku (tenant_id, sku_no);
